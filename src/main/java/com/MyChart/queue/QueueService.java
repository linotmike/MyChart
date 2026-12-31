package com.MyChart.queue;

import com.MyChart.audit.Audited;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.frontdesk.PatientRegistration;
import com.MyChart.frontdesk.PatientRegistrationRepository;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.models.Facility;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.FacilityType;
import com.MyChart.models.Patient;
import com.MyChart.models.PatientProviderGrant;
import com.MyChart.models.Provider;
import com.MyChart.models.ProviderFacilityAffiliation;
import com.MyChart.organizations.Organization;
import com.MyChart.organizations.OrganizationRepository;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.PatientProviderGrantRepository;
import com.MyChart.repositories.ProviderFacilityAffiliationRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.services.ClinicalAccess;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The walk-in queue. Most patients in Ethiopia walk in, so the front desk checks a registered patient in without
 * an appointment and they get the day's next number at that facility. Any doctor who works there calls the next
 * patient, which gives that doctor the record, and finishes the visit. Booked patients are checked in the same way.
 */
@Service
@Transactional
public class QueueService {
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");

    private final QueueEntryRepository queue;
    private final PatientRegistrationRepository registrations;
    private final OrganizationRepository organizations;
    private final FacilityRepository facilities;
    private final ProviderRepository providers;
    private final ProviderFacilityAffiliationRepository affiliations;
    private final AppointmentRepository appointments;
    private final PatientProviderGrantRepository grants;
    private final ClinicalAccess access;

    private com.MyChart.settings.HospitalSettingsService hospitalSettings;

    @org.springframework.beans.factory.annotation.Autowired
    void setHospitalSettings(com.MyChart.settings.HospitalSettingsService hospitalSettings) { this.hospitalSettings = hospitalSettings; }

    public QueueService(QueueEntryRepository queue, PatientRegistrationRepository registrations, OrganizationRepository organizations,
                        FacilityRepository facilities, ProviderRepository providers, ProviderFacilityAffiliationRepository affiliations,
                        AppointmentRepository appointments, PatientProviderGrantRepository grants, ClinicalAccess access) {
        this.queue = queue;
        this.registrations = registrations;
        this.organizations = organizations;
        this.facilities = facilities;
        this.providers = providers;
        this.affiliations = affiliations;
        this.appointments = appointments;
        this.grants = grants;
        this.access = access;
    }

    public record CheckInRequest(@NotNull UUID patientId, @NotNull UUID facilityId, @NotNull Department department,
                                 UUID doctorId, @Size(max = 200) String reason) {}

    public record Entry(UUID id, int number, UUID facilityId, String facilityName, UUID patientId, String patientName,
                        String hospitalNumber, Department department, String reason, UUID requestedDoctorId, String requestedDoctor,
                        UUID doctorId, String doctor, QueueStatus status, Instant checkedInAt, Instant calledAt,
                        Instant finishedAt, Instant appointmentAt) {}

    public record Room(UUID facilityId, String facilityName, List<Entry> entries) {}

    // --- Front desk ---

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.QUEUE_CHECK_IN, patient = "#request.patientId()", resource = "#organizationId")
    public Entry checkIn(UUID organizationId, CheckInRequest request) {
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
        if (organization.getStatus() != FacilityStatus.ACTIVE) throw new ConflictException("This organization is suspended");
        PatientRegistration registration = registrations.findByPatient_IdAndOrganization_Id(request.patientId(), organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        Facility facility = facilities.findById(request.facilityId())
                .filter(f -> organizationId.equals(f.getOrganizationId()) && f.getStatus() == FacilityStatus.ACTIVE
                        && f.getType() != FacilityType.PHARMACY)
                .orElseThrow(() -> new BadRequestException("Choose an active hospital or clinic of this organization"));
        if (hospitalSettings != null) hospitalSettings.checkDepartment(organizationId, request.department());
        LocalDate today = LocalDate.now(ADDIS);
        Patient patient = registration.getPatient();
        if (queue.existsByFacility_IdAndQueueDateAndPatient_IdAndStatusIn(facility.getId(), today, patient.getId(),
                EnumSet.of(QueueStatus.WAITING, QueueStatus.WITH_DOCTOR))) {
            throw new ConflictException(patient.getGivenName() + " is already in today's queue here.");
        }
        Provider requested = request.doctorId() == null ? null : worksAt(request.doctorId(), facility.getId())
                .orElseThrow(() -> new BadRequestException("Choose a doctor who works at " + facility.getName()));
        Appointment booked = bookedToday(patient, facility.getId(), today, requested);
        if (requested == null && booked != null) requested = booked.getProvider();
        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason().trim();
        QueueEntry entry = queue.saveAndFlush(new QueueEntry(organization, facility, patient, today,
                queue.lastNumber(facility.getId(), today) + 1, request.department(), reason, requested, booked,
                access.currentAccount().getId()));
        return view(entry, registration.getHospitalNumber());
    }

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.QUEUE_VIEW, resource = "#facilityId")
    public List<Entry> day(UUID organizationId, UUID facilityId, LocalDate date) {
        Facility facility = facilities.findById(facilityId).filter(f -> organizationId.equals(f.getOrganizationId()))
                .orElseThrow(() -> new ResourceNotFoundException("Facility not found"));
        return views(queue.day(facility.getId(), date == null ? LocalDate.now(ADDIS) : date), organizationId);
    }

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.QUEUE_LEFT, patient = "#result?.patientId()", resource = "#entryId")
    public Entry leftByFrontDesk(UUID organizationId, UUID entryId) {
        QueueEntry entry = queue.lock(entryId).filter(e -> e.getOrganization().getId().equals(organizationId))
                .orElseThrow(() -> new ResourceNotFoundException("Queue entry not found"));
        if (!entry.getStatus().open()) throw new ConflictException("This visit is already finished");
        entry.finish(QueueStatus.LEFT, Instant.now());
        return view(entry, hospitalNumber(entry));
    }

    // --- Doctors ---

    /** Today's queue at every hospital or clinic where the signed-in doctor works. */
    @PreAuthorize("hasRole('PROVIDER')")
    @Audited(value = AccessAction.QUEUE_VIEW)
    public List<Room> waitingRooms() {
        Provider me = access.currentProvider();
        LocalDate today = LocalDate.now(ADDIS);
        return affiliations.workplacesOf(me.getId()).stream()
                .map(f -> new Room(f.getId(), f.getName(), views(queue.day(f.getId(), today), f.getOrganizationId())))
                .toList();
    }

    /** The first waiting patient who asked for this doctor or for any doctor. */
    @PreAuthorize("hasRole('PROVIDER')")
    @Audited(value = AccessAction.QUEUE_CALL, patient = "#result?.patientId()", resource = "#facilityId")
    public Entry callNext(UUID facilityId) {
        Provider me = doctorAt(facilityId);
        QueueEntry next = queue.day(facilityId, LocalDate.now(ADDIS)).stream()
                .filter(e -> e.getStatus() == QueueStatus.WAITING)
                .filter(e -> e.getRequestedProvider() == null || e.getRequestedProvider().getId().equals(me.getId()))
                .findFirst().orElseThrow(() -> new ConflictException("Nobody is waiting for you right now."));
        return call(me, queue.lock(next.getId()).orElseThrow());
    }

    @PreAuthorize("hasRole('PROVIDER')")
    @Audited(value = AccessAction.QUEUE_CALL, patient = "#result?.patientId()", resource = "#entryId")
    public Entry call(UUID entryId) {
        QueueEntry entry = queue.lock(entryId).orElseThrow(() -> new ResourceNotFoundException("Queue entry not found"));
        return call(doctorAt(entry.getFacility().getId()), entry);
    }

    @PreAuthorize("hasRole('PROVIDER')")
    @Audited(value = AccessAction.QUEUE_RETURN, patient = "#result?.patientId()", resource = "#entryId")
    public Entry backToQueue(UUID entryId) {
        QueueEntry entry = mine(entryId);
        entry.backToWaiting();
        return view(entry, hospitalNumber(entry));
    }

    @PreAuthorize("hasRole('PROVIDER')")
    @Audited(value = AccessAction.QUEUE_DONE, patient = "#result?.patientId()", resource = "#entryId")
    public Entry done(UUID entryId) {
        QueueEntry entry = mine(entryId);
        entry.finish(QueueStatus.DONE, Instant.now());
        Appointment booked = entry.getAppointment();
        if (booked != null && booked.getStatus() == AppointmentStatus.SCHEDULED) booked.setStatus(AppointmentStatus.COMPLETED);
        return view(entry, hospitalNumber(entry));
    }

    @PreAuthorize("hasRole('PROVIDER')")
    @Audited(value = AccessAction.QUEUE_LEFT, patient = "#result?.patientId()", resource = "#entryId")
    public Entry leftByDoctor(UUID entryId) {
        QueueEntry entry = queue.lock(entryId).orElseThrow(() -> new ResourceNotFoundException("Queue entry not found"));
        doctorAt(entry.getFacility().getId());
        if (!entry.getStatus().open()) throw new ConflictException("This visit is already finished");
        entry.finish(QueueStatus.LEFT, Instant.now());
        return view(entry, hospitalNumber(entry));
    }

    private Entry call(Provider me, QueueEntry entry) {
        if (entry.getStatus() != QueueStatus.WAITING) {
            throw new ConflictException(entry.getStatus() == QueueStatus.WITH_DOCTOR
                    ? "Another doctor already called this patient." : "This visit is already finished.");
        }
        if (!entry.getQueueDate().equals(LocalDate.now(ADDIS))) throw new ConflictException("This queue entry is from another day.");
        // Calling a patient in gives this doctor the record, like booking them would.
        if (!access.providerHasPatient(me.getId(), entry.getPatient())) grants.save(new PatientProviderGrant(entry.getPatient(), me));
        entry.call(me, Instant.now());
        return view(entry, hospitalNumber(entry));
    }

    private QueueEntry mine(UUID entryId) {
        QueueEntry entry = queue.lock(entryId).orElseThrow(() -> new ResourceNotFoundException("Queue entry not found"));
        Provider me = access.currentProvider();
        if (entry.getStatus() != QueueStatus.WITH_DOCTOR || entry.getProvider() == null || !entry.getProvider().getId().equals(me.getId())) {
            throw new ConflictException("Only the doctor seeing this patient can do that.");
        }
        return entry;
    }

    private Provider doctorAt(UUID facilityId) {
        Provider me = access.currentProvider();
        if (!affiliations.existsById(new ProviderFacilityAffiliation.Key(me.getId(), facilityId))) {
            throw new org.springframework.security.access.AccessDeniedException("You don't work at this facility");
        }
        return me;
    }

    private java.util.Optional<Provider> worksAt(UUID doctorId, UUID facilityId) {
        if (!affiliations.existsById(new ProviderFacilityAffiliation.Key(doctorId, facilityId))) return java.util.Optional.empty();
        return providers.findById(doctorId).filter(p -> p.getAccount() != null && p.getAccount().isEnabled());
    }

    /** Today's scheduled appointment with a doctor who works at this facility, preferring the doctor asked for. */
    private Appointment bookedToday(Patient patient, UUID facilityId, LocalDate today, Provider requested) {
        Instant from = today.atStartOfDay(ADDIS).toInstant();
        Instant to = today.plusDays(1).atStartOfDay(ADDIS).toInstant();
        return appointments.findByPatient_IdOrderByStartsAtDesc(patient.getId()).stream()
                .filter(a -> a.getStatus() == AppointmentStatus.SCHEDULED)
                .filter(a -> !a.getStartsAt().isBefore(from) && a.getStartsAt().isBefore(to))
                .filter(a -> affiliations.existsById(new ProviderFacilityAffiliation.Key(a.getProvider().getId(), facilityId)))
                .filter(a -> requested == null || a.getProvider().getId().equals(requested.getId()))
                .min(java.util.Comparator.comparing(Appointment::getStartsAt)).orElse(null);
    }

    private List<Entry> views(List<QueueEntry> entries, UUID organizationId) {
        Map<UUID, String> numbers = new HashMap<>();
        return entries.stream().map(e -> view(e, numbers.computeIfAbsent(e.getPatient().getId(),
                id -> registrations.findByPatient_IdAndOrganization_Id(id, organizationId)
                        .map(PatientRegistration::getHospitalNumber).orElse("")))).toList();
    }

    private String hospitalNumber(QueueEntry entry) {
        return registrations.findByPatient_IdAndOrganization_Id(entry.getPatient().getId(), entry.getOrganization().getId())
                .map(PatientRegistration::getHospitalNumber).orElse(null);
    }

    private static Entry view(QueueEntry e, String hospitalNumber) {
        Patient p = e.getPatient();
        return new Entry(e.getId(), e.getQueueNumber(), e.getFacility().getId(), e.getFacility().getName(), p.getId(),
                p.getGivenName() + " " + p.getFamilyName(), hospitalNumber == null || hospitalNumber.isEmpty() ? null : hospitalNumber,
                e.getDepartment(), e.getReason(),
                e.getRequestedProvider() == null ? null : e.getRequestedProvider().getId(),
                e.getRequestedProvider() == null ? null : e.getRequestedProvider().getDisplayName(),
                e.getProvider() == null ? null : e.getProvider().getId(),
                e.getProvider() == null ? null : e.getProvider().getDisplayName(), e.getStatus(), e.getCheckedInAt(),
                e.getCalledAt(), e.getFinishedAt(), e.getAppointment() == null ? null : e.getAppointment().getStartsAt());
    }
}
