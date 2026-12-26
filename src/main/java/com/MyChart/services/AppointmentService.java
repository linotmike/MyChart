package com.MyChart.services;

import com.MyChart.connect.ConnectedRecords;
import com.MyChart.audit.Audited;
import com.MyChart.models.AccessAction;
import com.MyChart.dto.AppointmentResponse;
import com.MyChart.dto.BookAppointmentRequest;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.exceptions.SlotUnavailableException;
import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.models.AppointmentChange;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import com.MyChart.models.ProviderAvailability;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.ProviderAvailabilityRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.repositories.ProviderTimeOffRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class AppointmentService {

    private final AppointmentRepository appointmentRepository;
    private final PatientRepository patientRepository;
    private final ProviderRepository providerRepository;
    private final ProviderAvailabilityRepository availabilityRepository;
    private final ProviderTimeOffRepository timeOffRepository;
    private final ZoneId timeZone;
    private final Duration slotDuration;
    private final ClinicalAccess access;
    private com.MyChart.repositories.PatientProviderGrantRepository grants;

    /** Optional so unit tests can build the service without it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setGrants(com.MyChart.repositories.PatientProviderGrantRepository grants) { this.grants = grants; }

    public AppointmentService(
            AppointmentRepository appointmentRepository,
            PatientRepository patientRepository,
            ProviderRepository providerRepository,
            ProviderAvailabilityRepository availabilityRepository,
            ProviderTimeOffRepository timeOffRepository,
            ClinicalAccess access,
            @Value("${mychart.scheduling.time-zone}") String timeZone,
            @Value("${mychart.scheduling.slot-duration-minutes}") long slotDurationMinutes
    ) {
        this.appointmentRepository = appointmentRepository;
        this.patientRepository = patientRepository;
        this.providerRepository = providerRepository;
        this.availabilityRepository = availabilityRepository;
        this.timeOffRepository = timeOffRepository;
        this.access = access;
        this.timeZone = ZoneId.of(timeZone);
        this.slotDuration = Duration.ofMinutes(slotDurationMinutes);
    }

    @PreAuthorize("@clinicalAccess.canBook(#patientId, #request.providerId())")
    @Audited(value = AccessAction.APPOINTMENT_BOOK, patient = "#patientId", resource = "#result?.id()")
    public AppointmentResponse book(UUID patientId, BookAppointmentRequest request) {
        Patient patient = patientRepository.findById(patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        Provider provider = providerRepository.findByIdForUpdate(request.providerId())
                .orElseThrow(() -> new ResourceNotFoundException("Provider not found"));
        Instant startsAt = request.startsAt();
        Instant endsAt = startsAt.plus(slotDuration);

        if (!startsAt.isAfter(Instant.now())) {
            throw new BadRequestException("Appointment must start in the future");
        }
        if (!isPublishedSlot(provider.getId(), startsAt)) {
            throw new SlotUnavailableException("Requested time is not an available appointment slot");
        }
        if (!timeOffRepository.findByProvider_IdAndStartsAtLessThanAndEndsAtGreaterThan(
                provider.getId(), endsAt, startsAt).isEmpty()) {
            throw new SlotUnavailableException("Requested time is blocked by provider time off");
        }
        if (appointmentRepository.existsScheduledOverlap(provider.getId(), startsAt, endsAt)) {
            throw new SlotUnavailableException("Requested appointment slot is already booked");
        }

        Appointment appointment = new Appointment();
        appointment.setPatient(patient);
        appointment.setProvider(provider);
        appointment.setStartsAt(startsAt);
        appointment.setEndsAt(endsAt);
        // Booked by the hospital front desk with one of its doctors who does not have this patient yet: the doctor
        // gets the record so they can see the patient. The patient sees the doctor on their sharing list.
        if (grants != null && !access.providerHasPatient(provider.getId(), patient)) {
            grants.save(new com.MyChart.models.PatientProviderGrant(patient, provider));
        }
        return AppointmentResponse.from(appointmentRepository.save(appointment));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.APPOINTMENT_LIST, patient = "#patientId")
    public List<AppointmentResponse> listForPatient(UUID patientId) {
        if (!patientRepository.existsById(patientId)) {
            throw new ResourceNotFoundException("Patient not found");
        }
        return appointmentRepository.findByPatient_IdOrderByStartsAtDesc(patientId).stream()
                .map(AppointmentResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canManageProvider(#providerId)")
    @Audited(value = AccessAction.PROVIDER_SCHEDULE_VIEW, resource = "#providerId")
    public List<AppointmentResponse> listForProvider(UUID providerId) {
        if (!providerRepository.existsById(providerId)) {
            throw new ResourceNotFoundException("Provider not found");
        }
        return appointmentRepository.findByProvider_IdOrderByStartsAtAsc(providerId).stream()
                .filter(appointment -> access.canReadPatient(appointment.getPatient().getId()))
                .map(AppointmentResponse::from)
                .toList();
    }

    @PreAuthorize("@clinicalAccess.canManageAppointment(#patientId, #appointmentId)")
    @Audited(value = AccessAction.APPOINTMENT_CANCEL, patient = "#patientId", resource = "#appointmentId")
    public AppointmentResponse cancelForPatient(UUID patientId, UUID appointmentId) {
        Appointment appointment = appointmentRepository.findForUpdate(appointmentId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found"));
        ConnectedRecords.requireLocalVisit(appointment.getSourceFacility());
        if (appointment.getStatus() != AppointmentStatus.SCHEDULED) {
            throw new BadRequestException("Only scheduled appointments can be cancelled");
        }
        if (!appointment.getStartsAt().isAfter(Instant.now())) {
            throw new BadRequestException("A started appointment cannot be cancelled");
        }
        appointment.setStatus(AppointmentStatus.CANCELLED);
        appointment.markChanged(AppointmentChange.CANCELLED, Instant.now());
        return AppointmentResponse.from(appointment);
    }

    @PreAuthorize("@clinicalAccess.canManageAppointment(#patientId, #appointmentId)")
    @Audited(value = AccessAction.APPOINTMENT_RESCHEDULE, patient = "#patientId", resource = "#appointmentId")
    public AppointmentResponse reschedule(UUID patientId, UUID appointmentId, Instant startsAt) {
        UUID providerId = appointmentRepository.findProviderId(appointmentId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found"));
        providerRepository.findByIdForUpdate(providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Provider not found"));
        Appointment appointment = appointmentRepository.findForUpdate(appointmentId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found"));
        ConnectedRecords.requireLocalVisit(appointment.getSourceFacility());
        if (appointment.getStatus() != AppointmentStatus.SCHEDULED
                || !appointment.getStartsAt().isAfter(Instant.now())) {
            throw new BadRequestException("Only future scheduled appointments can be rescheduled");
        }
        Instant endsAt = startsAt.plus(slotDuration);
        if (!startsAt.isAfter(Instant.now())) throw new BadRequestException("Appointment must start in the future");
        if (!isPublishedSlot(providerId, startsAt)
                || !timeOffRepository.findByProvider_IdAndStartsAtLessThanAndEndsAtGreaterThan(
                        providerId, endsAt, startsAt).isEmpty()
                || appointmentRepository.existsScheduledOverlapExcluding(
                        providerId, startsAt, endsAt, appointmentId)) {
            throw new SlotUnavailableException("Requested appointment slot is unavailable");
        }
        if (!startsAt.equals(appointment.getStartsAt())) {
            appointment.setStartsAt(startsAt);
            appointment.setEndsAt(endsAt);
            appointment.markChanged(AppointmentChange.RESCHEDULED, Instant.now());
        }
        return AppointmentResponse.from(appointment);
    }

    private boolean isPublishedSlot(UUID providerId, Instant startsAt) {
        LocalDateTime localStart = LocalDateTime.ofInstant(startsAt, timeZone);
        LocalDate date = localStart.toLocalDate();
        List<ProviderAvailability> windows = availabilityRepository
                .findByProvider_IdAndDayOfWeekOrderByStartTimeAsc(providerId, localStart.getDayOfWeek());
        for (ProviderAvailability window : windows) {
            LocalDateTime windowStart = LocalDateTime.of(date, window.getStartTime());
            LocalDateTime windowEnd = LocalDateTime.of(date, window.getEndTime());
            for (LocalDateTime slot = windowStart;
                    !slot.plus(slotDuration).isAfter(windowEnd);
                    slot = slot.plus(slotDuration)) {
                if (slot.atZone(timeZone).toInstant().equals(startsAt)) {
                    return true;
                }
            }
        }
        return false;
    }
}
