package com.MyChart.config;

import com.MyChart.dto.BillingDtos.CreateBillRequest;
import com.MyChart.dto.ClinicalRecordDtos.PrescribeMedicationRequest;
import com.MyChart.dto.ClinicalRecordDtos.RecordAllergyRequest;
import com.MyChart.dto.ClinicalRecordDtos.RecordConditionRequest;
import com.MyChart.dto.CreateEncounterRequest;
import com.MyChart.dto.CreatePatientRequest;
import com.MyChart.dto.LabResultDtos.ComponentInput;
import com.MyChart.dto.LabResultDtos.RecordResultRequest;
import com.MyChart.dto.MessagingDtos.ReplyRequest;
import com.MyChart.dto.MessagingDtos.StartThreadRequest;
import com.MyChart.dto.BookAppointmentRequest;
import com.MyChart.dto.ReplaceAvailabilityRequest;
import com.MyChart.dto.WeeklyAvailabilityWindowRequest;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.AllergySeverity;
import com.MyChart.models.EncounterStatus;
import com.MyChart.models.LabResultStatus;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import com.MyChart.models.StaffAssignment;
import com.MyChart.models.StaffMembership;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.repositories.StaffAssignmentRepository;
import com.MyChart.repositories.StaffMembershipRepository;
import com.MyChart.services.AppointmentService;
import com.MyChart.services.BillingService;
import com.MyChart.services.ClinicalRecordService;
import com.MyChart.services.EncounterService;
import com.MyChart.services.LabResultService;
import com.MyChart.services.MessagingService;
import com.MyChart.services.PatientService;
import com.MyChart.services.ProviderService;
import com.MyChart.utils.PasswordHasher;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import com.MyChart.organizations.OrganizationRole;
import com.MyChart.organizations.OrganizationService;
import com.MyChart.services.FacilityService;
import com.MyChart.frontdesk.FrontDeskService;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Synthetic fixtures use the real clinic services and leave their normal audit history. */
@Component
@Profile({"local", "staging"})
public class SyntheticClinicFactory {
    public record Specification(String doctor, String staff, String patient, String password, String label,
                                UUID organizationId, UUID facilityId) {}
    public record Clinic(UUID providerId, UUID patientId, List<UUID> accountIds) {}
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");

    private final AccountRepository accounts;
    private final ProviderRepository providers;
    private final PatientRepository patients;
    private final StaffMembershipRepository memberships;
    private final StaffAssignmentRepository assignments;
    private final PasswordHasher hasher;
    private final PatientService patientService;
    private final ClinicalRecordService records;
    private final LabResultService results;
    private final ProviderService providerService;
    private final AppointmentService appointments;
    private final EncounterService encounters;
    private final BillingService billing;
    private final MessagingService messaging;
    private final OrganizationService organizations;
    private final FacilityService facilities;
    private final FrontDeskService frontDesk;

    public SyntheticClinicFactory(AccountRepository accounts, ProviderRepository providers, PatientRepository patients,
                          StaffMembershipRepository memberships, StaffAssignmentRepository assignments,
                          PasswordHasher hasher, PatientService patientService, ClinicalRecordService records,
                          LabResultService results, ProviderService providerService, AppointmentService appointments,
                          EncounterService encounters, BillingService billing, MessagingService messaging,
                          OrganizationService organizations, FacilityService facilities, FrontDeskService frontDesk) {
        this.accounts = accounts;
        this.providers = providers;
        this.patients = patients;
        this.memberships = memberships;
        this.assignments = assignments;
        this.hasher = hasher;
        this.patientService = patientService;
        this.records = records;
        this.results = results;
        this.providerService = providerService;
        this.appointments = appointments;
        this.encounters = encounters;
        this.billing = billing;
        this.messaging = messaging;
        this.organizations = organizations;
        this.facilities = facilities;
        this.frontDesk = frontDesk;
    }

    @Transactional
    public Clinic create(Specification spec) {
        Account doctorAccount = account(spec.doctor(), AccountRole.PROVIDER, spec.password());
        Account staff = account(spec.staff(), AccountRole.STAFF, spec.password());
        Provider doctor = new Provider();
        doctor.setDisplayName(spec.label() == null ? "Dr. Hana Tesfaye" : spec.label() + " doctor");
        doctor.setAccount(doctorAccount);
        doctor = providers.saveAndFlush(doctor);
        UUID doctorId = doctor.getId();
        if (spec.facilityId() != null) {
            organizations.addMember(spec.organizationId(),
                    new OrganizationService.MemberRequest(spec.doctor(), OrganizationRole.ADMIN));
            organizations.addMember(spec.organizationId(),
                    new OrganizationService.MemberRequest(spec.staff(), OrganizationRole.BILLING));
            facilities.affiliate(spec.facilityId(), doctorId);
        }

        // The doctor opens the clinic: office hours, then the patient's chart.
        UUID patientId = as(spec.doctor(), "PROVIDER", () -> {
            providerService.replaceAvailability(doctorId, new ReplaceAvailabilityRequest(weekdayHours()));
            var request = new CreatePatientRequest(
                    spec.label() == null ? "Abebe" : "Sample", spec.label() == null ? "Bekele" : spec.label(),
                    LocalDate.of(1984, 3, 12), null, spec.label() == null ? "+251911000000" : null, null);
            UUID id = spec.organizationId() == null ? patientService.createPatient(request).id()
                    : frontDesk.register(spec.organizationId(), new FrontDeskService.RegisterRequest(
                            request.givenName(), request.familyName(), request.dateOfBirth(), request.nationalId(),
                            request.phoneNumber(), "SAMPLE-001", doctorId, false)).id();

            records.recordCondition(id, new RecordConditionRequest("Essential hypertension", "I10",
                    LocalDate.now(ADDIS).minusYears(3)));
            records.recordCondition(id, new RecordConditionRequest("Type 2 diabetes mellitus", "E11.9",
                    LocalDate.now(ADDIS).minusYears(1)));
            records.recordAllergy(id, new RecordAllergyRequest("Penicillin", "Hives", AllergySeverity.MODERATE));
            records.prescribe(id, new PrescribeMedicationRequest("Amlodipine", "5 mg tablet",
                    "Take 1 tablet by mouth once daily in the morning.", LocalDate.now(ADDIS).minusMonths(8), 3));
            records.prescribe(id, new PrescribeMedicationRequest("Metformin", "500 mg tablet",
                    "Take 1 tablet by mouth twice daily with meals.", LocalDate.now(ADDIS).minusMonths(6), 5));

            Instant twoWeeksAgo = Instant.now().minus(14, ChronoUnit.DAYS);
            encounters.createPatientEncounter(id, new CreateEncounterRequest(
                    twoWeeksAgo.atZone(ADDIS).toOffsetDateTime(), "Follow-up visit", EncounterStatus.COMPLETED));
            results.record(id, new RecordResultRequest("Lipid panel", twoWeeksAgo, LabResultStatus.FINAL, null, List.of(
                    new ComponentInput("Total cholesterol", "212", "mg/dL", null, new BigDecimal("200"), false),
                    new ComponentInput("HDL cholesterol", "38", "mg/dL", new BigDecimal("40"), null, false),
                    new ComponentInput("LDL cholesterol", "128", "mg/dL", null, new BigDecimal("130"), false),
                    new ComponentInput("Triglycerides", "160", "mg/dL", null, new BigDecimal("150"), false)),
                    "Cholesterol is a little high. Let's talk about diet at your next visit.", true));
            results.record(id, new RecordResultRequest("Hemoglobin A1c", twoWeeksAgo, LabResultStatus.FINAL, null, List.of(
                    new ComponentInput("Hemoglobin A1c", "6.8", "%", new BigDecimal("4.0"), new BigDecimal("5.6"), false)),
                    "Better than last time. Keep taking metformin.", true));
            // Waiting for the doctor's review, so the In Basket has something in it.
            results.record(id, new RecordResultRequest("Basic metabolic panel", Instant.now().minus(1, ChronoUnit.DAYS),
                    LabResultStatus.PRELIMINARY, null, List.of(
                    new ComponentInput("Sodium", "139", "mmol/L", new BigDecimal("135"), new BigDecimal("145"), false),
                    new ComponentInput("Potassium", "4.1", "mmol/L", new BigDecimal("3.5"), new BigDecimal("5.1"), false),
                    new ComponentInput("Creatinine", "1.0", "mg/dL", new BigDecimal("0.7"), new BigDecimal("1.3"), false)),
                    null, false));

            billing.create(id, new CreateBillRequest("Follow-up visit", LocalDate.now(ADDIS).minusDays(14),
                    LocalDate.now(ADDIS).plusDays(16), new BigDecimal("450.00"), spec.facilityId()));
            billing.create(id, new CreateBillRequest("Laboratory tests", LocalDate.now(ADDIS).minusDays(14),
                    LocalDate.now(ADDIS).plusDays(16), new BigDecimal("780.00"), spec.facilityId()));
            return id;
        });

        Patient patient = patients.findById(patientId).orElseThrow();
        Account patientAccount = account(spec.patient(), AccountRole.PATIENT, spec.password());
        patient.setAccount(patientAccount);
        patients.saveAndFlush(patient);

        memberships.saveAndFlush(new StaffMembership(doctor, staff));
        assignments.saveAndFlush(new StaffAssignment(patient, doctor, staff));

        // The patient books a visit, asks for a refill and writes to the doctor.
        UUID threadId = as(spec.patient(), "PATIENT", () -> {
            appointments.book(patientId, new BookAppointmentRequest(doctorId, nextSlot(doctorId, 2)));
            UUID amlodipine = records.medications(patientId).stream()
                    .filter(medication -> medication.name().equals("Amlodipine")).findFirst().orElseThrow().id();
            records.requestRefill(patientId, amlodipine);
            return messaging.start(new StartThreadRequest(doctorId, patientId, "Question about my blood pressure",
                    "Hello doctor, my home readings have been around 145/92 in the mornings. Should I change anything?"))
                    .id();
        });
        as(spec.doctor(), "PROVIDER", () -> messaging.reply(threadId, new ReplyRequest(
                "Thank you for sending these. Keep taking amlodipine and bring your readings to your next visit. "
                        + "If you get a headache with readings above 180/110, go to the emergency department.")));
        return new Clinic(doctorId, patientId, List.of(doctorAccount.getId(), staff.getId(), patientAccount.getId()));
    }

    private Account account(String email, AccountRole role, String password) {
        return accounts.saveAndFlush(new Account(email, hasher.hash(password), role));
    }

    private static List<WeeklyAvailabilityWindowRequest> weekdayHours() {
        List<WeeklyAvailabilityWindowRequest> windows = new ArrayList<>();
        for (DayOfWeek day : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY)) {
            windows.add(new WeeklyAvailabilityWindowRequest(day, LocalTime.of(8, 30), LocalTime.of(12, 0)));
            windows.add(new WeeklyAvailabilityWindowRequest(day, LocalTime.of(13, 30), LocalTime.of(17, 0)));
        }
        return windows;
    }

    /** The {@code index}-th free slot on the first clinic day at least two days away. */
    private Instant nextSlot(UUID doctorId, int index) {
        LocalDate date = LocalDate.now(ADDIS).plusDays(2);
        for (int tries = 0; tries < 14; tries++, date = date.plusDays(1)) {
            var slots = providerService.getAvailableSlots(doctorId, date);
            if (slots.size() > index) return slots.get(index).startsAt();
        }
        throw new IllegalStateException("No open appointment slot found for the demo clinic");
    }

    private <T> T as(String email, String role, Supplier<T> work) {
        var previous = SecurityContextHolder.getContext();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(email, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        try {
            return work.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
