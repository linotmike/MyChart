package com.MyChart.frontdesk;

import com.MyChart.audit.Audited;
import com.MyChart.dto.BillingDtos;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.DuplicatePatientException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Account;
import com.MyChart.models.Appointment;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.Patient;
import com.MyChart.models.Payment;
import com.MyChart.models.PaymentMethod;
import com.MyChart.models.PaymentStatus;
import com.MyChart.models.Provider;
import com.MyChart.organizations.Organization;
import com.MyChart.organizations.OrganizationRepository;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.services.ClinicalAccess;
import com.MyChart.services.Notifier;
import com.MyChart.utils.PatientIdentifiers;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The hospital front desk: registers patients at the hospital, finds them, sees their appointments and bills here,
 * and summarizes the day's counter payments. It never opens the clinical record: health issues, medications,
 * results, visit notes and messages stay with the care team.
 */
@Service
@Transactional
public class FrontDeskService {
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    private static final int SEARCH_LIMIT = 50;

    private final PatientRegistrationRepository registrations;
    private final OrganizationRepository organizations;
    private final PatientRepository patients;
    private final AccountRepository accounts;
    private final ClinicalAccess access;
    private final Notifier notifier;
    private final com.MyChart.repositories.FacilityRepository facilities;
    private com.MyChart.settings.HospitalSettingsService hospitalSettings;
    private PatientInvitationService patientInvitations;

    @org.springframework.beans.factory.annotation.Autowired
    void setPatientInvitations(PatientInvitationService patientInvitations) { this.patientInvitations = patientInvitations; }

    @org.springframework.beans.factory.annotation.Autowired
    void setHospitalSettings(com.MyChart.settings.HospitalSettingsService hospitalSettings) { this.hospitalSettings = hospitalSettings; }
    private com.MyChart.queue.QueueEntryRepository queueEntries;

    @org.springframework.beans.factory.annotation.Autowired
    void setQueueEntries(com.MyChart.queue.QueueEntryRepository queueEntries) { this.queueEntries = queueEntries; }

    public FrontDeskService(PatientRegistrationRepository registrations, OrganizationRepository organizations,
                            PatientRepository patients, AccountRepository accounts, ClinicalAccess access, Notifier notifier,
                            com.MyChart.repositories.FacilityRepository facilities) {
        this.facilities = facilities;
        this.registrations = registrations;
        this.organizations = organizations;
        this.patients = patients;
        this.accounts = accounts;
        this.access = access;
        this.notifier = notifier;
    }

    public record Desk(UUID organizationId, String name, List<Place> facilities, List<Doctor> doctors,
                       com.MyChart.settings.HospitalSettingsService.Settings settings) {}
    public record Place(UUID id, String name) {}
    public record Doctor(UUID id, String name) {}

    /** What the patient list shows: no clinical information, and only the end of the Fayda number. */
    public record DeskPatient(UUID id, String givenName, String familyName, LocalDate dateOfBirth, String phoneNumber,
                              String nationalIdLast4, String hospitalNumber, Instant registeredAt, boolean hasMyChartAccount) {}

    public record DeskAppointment(UUID id, UUID patientId, String patientName, String hospitalNumber, UUID doctorId,
                                  String doctorName, Instant startsAt, Instant endsAt, String status) {}

    public record DeskWalkIn(UUID id, int number, LocalDate date, String facility, String department, String doctor, String status,
                             Instant checkedInAt) {}

    public record PatientDetail(DeskPatient patient, List<DeskAppointment> appointments, List<DeskWalkIn> walkIns,
                                PatientInvitationService.Pending invitation) {}

    public record RegisterRequest(@NotBlank @Size(max = 100) String givenName, @NotBlank @Size(max = 100) String familyName,
                                  @NotNull @Past LocalDate dateOfBirth, @Size(max = 32) String nationalId,
                                  @Size(max = 24) String phoneNumber,
                                  @Size(max = 40) @Pattern(regexp = "^[A-Za-z0-9/_-]*$", message = "Use letters, numbers, / _ or -") String hospitalNumber,
                                  UUID doctorId, Boolean acknowledgePossibleDuplicate) {}

    public record LinkRequest(@NotBlank @Size(max = 32) String nationalId, @NotNull @Past LocalDate dateOfBirth,
                              @Size(max = 40) @Pattern(regexp = "^[A-Za-z0-9/_-]*$", message = "Use letters, numbers, / _ or -") String hospitalNumber) {}

    public record CounterPaymentLine(String receipt, Instant receivedAt, String patientName, String description,
                                     BigDecimal amountEtb, PaymentMethod method, String reference, String receivedBy, String status) {}
    public record CashierTotal(String receivedBy, PaymentMethod method, int count, BigDecimal totalEtb) {}
    public record DaySummary(LocalDate date, BigDecimal totalEtb, List<CashierTotal> totals, List<CounterPaymentLine> payments) {}

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    public Desk desk(UUID organizationId) {
        Organization organization = organization(organizationId);
        List<Place> places = facilities.findByOrganization_IdOrderByNameAsc(organizationId).stream()
                .filter(f -> f.getStatus() == FacilityStatus.ACTIVE)
                .map(f -> new Place(f.getId(), f.getName())).toList();
        List<Doctor> doctors = registrations.doctorsAt(organizationId).stream()
                .map(p -> new Doctor(p.getId(), p.getDisplayName())).toList();
        return new Desk(organizationId, organization.getName(), places, doctors,
                organization.getKind() == com.MyChart.organizations.OrganizationKind.PHARMACY ? null : hospitalSettings.get(organizationId));
    }

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.FRONT_DESK_PATIENT_SEARCH, resource = "#organizationId")
    public List<DeskPatient> search(UUID organizationId, String query) {
        String q = query == null ? "" : query.trim();
        if (q.length() > 100) throw new BadRequestException("Search for at most 100 characters");
        String lower = q.toLowerCase(Locale.ROOT);
        String phone = "";
        String nationalId = "";
        if (!q.isEmpty()) {
            try { phone = Objects.requireNonNullElse(PatientIdentifiers.phoneNumber(q), ""); } catch (RuntimeException notAPhone) { phone = ""; }
            try { nationalId = Objects.requireNonNullElse(PatientIdentifiers.nationalId(q), ""); } catch (RuntimeException notAnId) { nationalId = ""; }
        }
        return registrations.search(organizationId, lower.isEmpty() ? "" : "%" + lower.replace("%", "").replace("_", "") + "%",
                        lower, phone, nationalId, PageRequest.of(0, SEARCH_LIMIT))
                .stream().map(FrontDeskService::view).toList();
    }

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.FRONT_DESK_PATIENT_REGISTER, patient = "#result?.id()", resource = "#organizationId")
    public DeskPatient register(UUID organizationId, RegisterRequest request) {
        Organization organization = organization(organizationId);
        String nationalId = PatientIdentifiers.nationalId(request.nationalId());
        String phoneNumber = PatientIdentifiers.phoneNumber(request.phoneNumber());
        if (nationalId != null && patients.existsByNationalId(nationalId)) {
            // Says only that the number is in use. The front desk links an existing patient with their date of birth too.
            throw new DuplicatePatientException("national-id-taken",
                    "This Fayda number is already in MyChart. Use \"Find an existing patient\" with their date of birth.");
        }
        if (phoneNumber != null && !Boolean.TRUE.equals(request.acknowledgePossibleDuplicate())
                && patients.existsByPhoneNumberAndDateOfBirth(phoneNumber, request.dateOfBirth())) {
            throw new DuplicatePatientException(DuplicatePatientException.POSSIBLE_DUPLICATE,
                    "A patient with this phone number and date of birth is already in MyChart. "
                            + "Find them by Fayda number, or confirm this is a different person to continue.");
        }
        if (request.dateOfBirth().isBefore(LocalDate.of(1900, 1, 1))) throw new BadRequestException("Check the year of birth");
        String hospitalNumber = hospitalNumber(organizationId, request.hospitalNumber());
        Provider doctor = request.doctorId() == null ? null : doctorHere(organizationId, request.doctorId());
        Patient patient = new Patient();
        patient.setOwner(doctor);
        patient.setGivenName(request.givenName().trim());
        patient.setFamilyName(request.familyName().trim());
        patient.setDateOfBirth(request.dateOfBirth());
        patient.setNationalId(nationalId);
        patient.setPhoneNumber(phoneNumber);
        patient = patients.saveAndFlush(patient);
        PatientRegistration registration = registrations.saveAndFlush(
                new PatientRegistration(patient, organization, hospitalNumber, access.currentAccount().getId()));
        return view(registration);
    }

    /**
     * Registers someone already in MyChart, found by the Fayda number and date of birth they give at the desk. Any
     * mismatch gets the same answer, so the desk cannot find out who else is in MyChart. The patient is told.
     */
    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.FRONT_DESK_PATIENT_LINK, patient = "#result?.id()", resource = "#organizationId")
    public DeskPatient link(UUID organizationId, LinkRequest request) {
        Organization organization = organization(organizationId);
        String nationalId;
        try { nationalId = PatientIdentifiers.nationalId(request.nationalId()); } catch (RuntimeException invalid) { nationalId = null; }
        LocalDate born = request.dateOfBirth();
        Patient patient = nationalId == null ? null : patients.findByNationalId(nationalId)
                .filter(found -> born.equals(found.getDateOfBirth())).orElse(null);
        if (patient == null) {
            throw new ResourceNotFoundException("No MyChart record matches that Fayda number and date of birth. Check both, or register them as new.");
        }
        if (registrations.findByPatient_IdAndOrganization_Id(patient.getId(), organizationId).isPresent()) {
            throw new ConflictException("This patient is already registered here.");
        }
        String hospitalNumber = hospitalNumber(organizationId, request.hospitalNumber());
        PatientRegistration registration = registrations.saveAndFlush(
                new PatientRegistration(patient, organization, hospitalNumber, access.currentAccount().getId()));
        notifier.patient(patient, "Registered at " + organization.getName(),
                "You were registered at " + organization.getName() + ". Its front desk can now book your visits and bill you there.",
                "access");
        return view(registration);
    }

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.FRONT_DESK_PATIENT_VIEW, patient = "#patientId", resource = "#organizationId")
    public PatientDetail patient(UUID organizationId, UUID patientId) {
        PatientRegistration registration = registrations.findByPatient_IdAndOrganization_Id(patientId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        List<DeskAppointment> visits = registrations.appointmentsHere(patientId, organizationId, PageRequest.of(0, 30)).stream()
                .map(a -> appointment(a, registration.getHospitalNumber())).toList();
        List<DeskWalkIn> walkIns = queueEntries == null ? List.of() : queueEntries
                .findByPatient_IdAndOrganization_IdOrderByCheckedInAtDesc(patientId, organizationId).stream().limit(30)
                .map(q -> new DeskWalkIn(q.getId(), q.getQueueNumber(), q.getQueueDate(), q.getFacility().getName(),
                        q.getDepartment().name(), q.getProvider() != null ? q.getProvider().getDisplayName()
                        : q.getRequestedProvider() != null ? q.getRequestedProvider().getDisplayName() : null,
                        q.getStatus().name(), q.getCheckedInAt())).toList();
        return new PatientDetail(view(registration), visits, walkIns,
                patientInvitations == null ? null : patientInvitations.pending(organizationId, patientId));
    }

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.FRONT_DESK_PATIENT_VIEW, patient = "#patientId", resource = "#organizationId")
    public DeskPatient updateHospitalNumber(UUID organizationId, UUID patientId, String number) {
        PatientRegistration registration = registrations.findByPatient_IdAndOrganization_Id(patientId, organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        String next = number == null || number.isBlank() ? null : number.trim();
        if (next != null && !next.equalsIgnoreCase(registration.getHospitalNumber())) next = hospitalNumber(organizationId, next);
        registration.setHospitalNumber(next);
        return view(registration);
    }

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.FRONT_DESK_SCHEDULE_VIEW, resource = "#organizationId")
    public List<DeskAppointment> schedule(UUID organizationId, LocalDate date) {
        Instant from = date.atStartOfDay(ADDIS).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(ADDIS).toInstant();
        List<Appointment> day = registrations.schedule(organizationId, from, to);
        Map<UUID, String> numbers = new LinkedHashMap<>();
        for (Appointment a : day) {
            numbers.computeIfAbsent(a.getPatient().getId(), id -> registrations.findByPatient_IdAndOrganization_Id(id, organizationId)
                    .map(PatientRegistration::getHospitalNumber).orElse(null));
        }
        return day.stream().map(a -> appointment(a, numbers.get(a.getPatient().getId()))).toList();
    }

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.FRONT_DESK_DAY_SUMMARY, resource = "#organizationId")
    public DaySummary daySummary(UUID organizationId, LocalDate date) {
        Instant from = date.atStartOfDay(ADDIS).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(ADDIS).toInstant();
        List<Payment> taken = registrations.counterPayments(organizationId, from, to);
        Map<UUID, String> names = accounts.findAllById(taken.stream().map(Payment::getStartedByAccountId).distinct().toList())
                .stream().collect(Collectors.toMap(Account::getId, Account::getEmail, (a, b) -> a));
        Function<Payment, String> who = p -> names.getOrDefault(p.getStartedByAccountId(), "Unknown");
        List<CounterPaymentLine> lines = new ArrayList<>();
        Map<String, long[]> sums = new LinkedHashMap<>();
        long total = 0;
        for (Payment p : taken) {
            Patient patient = p.getBill().getPatient();
            lines.add(new CounterPaymentLine(p.getBill().getReceiptNumber(), p.getCompletedAt(),
                    patient.getGivenName() + " " + patient.getFamilyName(), p.getBill().getDescription(),
                    BillingDtos.etb(p.getAmountSantim()), p.getMethod(), p.getGatewayReference(), who.apply(p), p.getStatus().name()));
            // A refunded payment is listed but not counted in the cash to hand over.
            if (p.getStatus() != PaymentStatus.SUCCEEDED) continue;
            total += p.getAmountSantim();
            long[] sum = sums.computeIfAbsent(who.apply(p) + "\u0000" + p.getMethod().name(), k -> new long[2]);
            sum[0]++;
            sum[1] += p.getAmountSantim();
        }
        List<CashierTotal> totals = sums.entrySet().stream().map(e -> {
            String[] key = e.getKey().split("\u0000");
            return new CashierTotal(key[0], PaymentMethod.valueOf(key[1]), (int) e.getValue()[0], BillingDtos.etb(e.getValue()[1]));
        }).toList();
        return new DaySummary(date, BillingDtos.etb(total), totals, lines);
    }

    private Organization organization(UUID organizationId) {
        Organization organization = organizations.findById(organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
        if (organization.getStatus() != FacilityStatus.ACTIVE) throw new ConflictException("This organization is suspended");
        return organization;
    }

    private Provider doctorHere(UUID organizationId, UUID doctorId) {
        return registrations.doctorsAt(organizationId).stream().filter(p -> p.getId().equals(doctorId)).findFirst()
                .orElseThrow(() -> new BadRequestException("Choose a doctor who works here"));
    }

    private String hospitalNumber(UUID organizationId, String requested) {
        String number = requested == null || requested.isBlank() ? null : requested.trim();
        if (number == null) return hospitalSettings == null ? null : hospitalSettings.assignHospitalNumber(organizationId);
        if (number != null && registrations.existsByOrganization_IdAndHospitalNumberIgnoreCase(organizationId, number)) {
            throw new ConflictException("Hospital number " + number + " is already used for another patient here");
        }
        return number;
    }

    private static DeskPatient view(PatientRegistration registration) {
        Patient p = registration.getPatient();
        String id = p.getNationalId();
        return new DeskPatient(p.getId(), p.getGivenName(), p.getFamilyName(), p.getDateOfBirth(), p.getPhoneNumber(),
                id == null || id.length() < 4 ? null : id.substring(id.length() - 4), registration.getHospitalNumber(),
                registration.getRegisteredAt(), p.getAccount() != null);
    }

    private static DeskAppointment appointment(Appointment a, String hospitalNumber) {
        Patient p = a.getPatient();
        return new DeskAppointment(a.getId(), p.getId(), p.getGivenName() + " " + p.getFamilyName(), hospitalNumber,
                a.getProvider().getId(), a.getProvider().getDisplayName(), a.getStartsAt(), a.getEndsAt(), a.getStatus().name());
    }
}
