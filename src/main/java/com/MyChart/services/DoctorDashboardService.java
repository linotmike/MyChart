package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.models.AccessAction;
import com.MyChart.dto.CreateReviewItemRequest;
import com.MyChart.dto.DashboardAppointmentResponse;
import com.MyChart.dto.DoctorDashboardResponse;
import com.MyChart.dto.PageResponse;
import com.MyChart.dto.ReviewItemResponse;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.models.DoctorReviewItem;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.DoctorReviewItemRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.ProviderRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class DoctorDashboardService {
    private final ClinicalAccess access;
    private final AppointmentRepository appointments;
    private final DoctorReviewItemRepository items;
    private final ProviderRepository providers;
    private final PatientRepository patients;
    private final ZoneId zone;

    public DoctorDashboardService(ClinicalAccess access, AppointmentRepository appointments,
            DoctorReviewItemRepository items, ProviderRepository providers, PatientRepository patients,
            @Value("${mychart.scheduling.time-zone}") String timeZone) {
        this.access = access;
        this.appointments = appointments;
        this.items = items;
        this.providers = providers;
        this.patients = patients;
        this.zone = ZoneId.of(timeZone);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canManageProvider(#providerId)")
    @Audited(value = AccessAction.PROVIDER_SCHEDULE_VIEW, resource = "#providerId")
    public DoctorDashboardResponse overview(UUID providerId) {
        Instant now = Instant.now();
        var date = now.atZone(zone).toLocalDate();
        Instant today = date.atStartOfDay(zone).toInstant();
        Instant tomorrow = date.plusDays(1).atStartOfDay(zone).toInstant();
        var through = date.plusDays(30);
        Instant since = now.minus(Duration.ofDays(7));
        return new DoctorDashboardResponse(date, zone.getId(), through, since,
                visible(appointments.findByProvider_IdAndStatusAndStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAtAsc(
                        providerId, AppointmentStatus.SCHEDULED, today, tomorrow), providerId),
                visible(appointments.findByProvider_IdAndStatusAndStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAtAsc(
                        providerId, AppointmentStatus.SCHEDULED, tomorrow, through.plusDays(1).atStartOfDay(zone).toInstant()), providerId),
                visible(appointments.findByProvider_IdAndLastChangeIsNotNullAndLastChangedAtGreaterThanEqualOrderByLastChangedAtDesc(
                        providerId, since), providerId));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canManageProvider(#providerId)")
    @Audited(value = AccessAction.REVIEW_ITEM_LIST, resource = "#providerId")
    public PageResponse<ReviewItemResponse> list(UUID providerId, boolean reviewed, boolean highOnly, int page, int size) {
        var account = access.currentAccount();
        return PageResponse.from(items.findScoped(providerId, account.getRole() == AccountRole.STAFF,
                account.getId(), reviewed, highOnly, PageRequest.of(page, size)),
                ReviewItemResponse::from);
    }

    @PreAuthorize("@clinicalAccess.canManageProvider(#providerId) and @clinicalAccess.canBook(#patientId,#providerId)")
    @Audited(value = AccessAction.REVIEW_ITEM_CREATE, patient = "#patientId", resource = "#result?.id()")
    public ReviewItemResponse create(UUID providerId, UUID patientId, CreateReviewItemRequest request) {
        var provider = providers.findByIdForUpdate(providerId).orElseThrow(this::denied);
        var patient = patients.findByIdForUpdate(patientId).orElseThrow(this::denied);
        requireAccess(providerId, patientId);
        Appointment appointment = null;
        if (request.appointmentId() != null) {
            appointment = appointments.findByIdAndPatient_Id(request.appointmentId(), patientId)
                    .filter(value -> value.getProvider().getId().equals(providerId))
                    .orElseThrow(() -> new BadRequestException("Appointment must belong to this patient and provider"));
        }
        return ReviewItemResponse.from(items.saveAndFlush(new DoctorReviewItem(provider, patient, appointment,
                access.currentAccount(), request.priority(), request.summary().trim(),
                request.details() == null ? null : request.details().trim(), Instant.now())));
    }

    @PreAuthorize("hasAnyRole('PROVIDER','STAFF')")
    @Audited(value = AccessAction.REVIEW_ITEM_COMPLETE, patient = "#result?.patientId()", resource = "#itemId")
    public ReviewItemResponse review(UUID itemId) {
        var scope = items.findScope(itemId).orElseThrow(this::denied);
        requireAccess(scope.getProviderId(), scope.getPatientId());
        providers.findByIdForUpdate(scope.getProviderId()).orElseThrow(this::denied);
        patients.findByIdForUpdate(scope.getPatientId()).orElseThrow(this::denied);
        requireAccess(scope.getProviderId(), scope.getPatientId());
        var item = items.findForUpdate(itemId).orElseThrow(this::denied);
        if (item.getReviewedAt() != null) throw new ConflictException("Item is already reviewed");
        item.review(access.currentAccount(), Instant.now());
        return ReviewItemResponse.from(item);
    }

    private List<DashboardAppointmentResponse> visible(List<Appointment> values, UUID providerId) {
        return values.stream().filter(value -> access.canBook(value.getPatient().getId(), providerId))
                .map(DashboardAppointmentResponse::from).toList();
    }

    private void requireAccess(UUID providerId, UUID patientId) {
        if (!access.canManageProvider(providerId) || !access.canBook(patientId, providerId)) throw denied();
    }

    private AccessDeniedException denied() { return new AccessDeniedException("Access denied"); }
}
