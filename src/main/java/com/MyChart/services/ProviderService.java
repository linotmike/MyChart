package com.MyChart.services;

import com.MyChart.dto.AvailabilityWindowResponse;
import com.MyChart.dto.AvailableSlotResponse;
import com.MyChart.dto.CreateProviderRequest;
import com.MyChart.dto.CreateTimeOffRequest;
import com.MyChart.dto.ProviderResponse;
import com.MyChart.dto.ReplaceAvailabilityRequest;
import com.MyChart.dto.WeeklyAvailabilityWindowRequest;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.exceptions.SlotUnavailableException;
import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.models.Provider;
import com.MyChart.models.ProviderAvailability;
import com.MyChart.models.ProviderTimeOff;
import com.MyChart.repositories.AppointmentRepository;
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
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class ProviderService {

    private final ProviderRepository providerRepository;
    private final ProviderAvailabilityRepository availabilityRepository;
    private final ProviderTimeOffRepository timeOffRepository;
    private final AppointmentRepository appointmentRepository;
    private final ZoneId timeZone;
    private final Duration slotDuration;

    public ProviderService(
            ProviderRepository providerRepository,
            ProviderAvailabilityRepository availabilityRepository,
            ProviderTimeOffRepository timeOffRepository,
            AppointmentRepository appointmentRepository,
            @Value("${mychart.scheduling.time-zone}") String timeZone,
            @Value("${mychart.scheduling.slot-duration-minutes}") long slotDurationMinutes
    ) {
        this.providerRepository = providerRepository;
        this.availabilityRepository = availabilityRepository;
        this.timeOffRepository = timeOffRepository;
        this.appointmentRepository = appointmentRepository;
        this.timeZone = ZoneId.of(timeZone);
        this.slotDuration = Duration.ofMinutes(slotDurationMinutes);
        if (slotDurationMinutes <= 0 || 60 % slotDurationMinutes != 0) {
            throw new IllegalArgumentException("Slot duration must be a positive divisor of 60 minutes");
        }
    }

    @PreAuthorize("denyAll()")
    public ProviderResponse createProvider(CreateProviderRequest request) {
        Provider provider = new Provider();
        provider.setDisplayName(request.displayName().trim());
        return ProviderResponse.from(providerRepository.save(provider));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('PROVIDER','STAFF','PATIENT')")
    public List<ProviderResponse> listProviders() {
        return providerRepository.findByAccount_EnabledTrueAndAccount_RoleOrderByDisplayNameAsc(
                com.MyChart.models.AccountRole.PROVIDER).stream()
                .map(ProviderResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadProvider(#providerId)")
    public List<AvailabilityWindowResponse> listAvailability(UUID providerId) {
        requireProvider(providerId);
        return availabilityRepository.findByProvider_IdOrderByDayOfWeekAscStartTimeAsc(providerId).stream()
                .map(AvailabilityWindowResponse::from)
                .toList();
    }

    @PreAuthorize("@clinicalAccess.canManageProvider(#providerId)")
    public List<AvailabilityWindowResponse> replaceAvailability(
            UUID providerId,
            ReplaceAvailabilityRequest request
    ) {
        Provider provider = lockProvider(providerId);
        validateAvailability(request.windows());
        availabilityRepository.deleteByProvider_Id(providerId);
        List<ProviderAvailability> saved = request.windows().stream()
                .map(window -> new ProviderAvailability(
                        provider,
                        window.dayOfWeek(),
                        window.startTime(),
                        window.endTime()
                ))
                .toList();
        return availabilityRepository.saveAll(saved).stream()
                .sorted(Comparator.comparing(ProviderAvailability::getDayOfWeek)
                        .thenComparing(ProviderAvailability::getStartTime))
                .map(AvailabilityWindowResponse::from)
                .toList();
    }

    @PreAuthorize("@clinicalAccess.canManageProvider(#providerId)")
    public void addTimeOff(UUID providerId, CreateTimeOffRequest request) {
        Provider provider = lockProvider(providerId);
        if (!request.endsAt().isAfter(request.startsAt())) {
            throw new BadRequestException("endsAt must be after startsAt");
        }
        if (!request.startsAt().isAfter(Instant.now())) {
            throw new BadRequestException("Time off must start in the future");
        }
        if (appointmentRepository.existsScheduledOverlap(providerId, request.startsAt(), request.endsAt())) {
            throw new SlotUnavailableException("Time off overlaps a scheduled appointment");
        }
        timeOffRepository.save(new ProviderTimeOff(provider, request.startsAt(), request.endsAt()));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadProvider(#providerId)")
    public List<AvailableSlotResponse> getAvailableSlots(UUID providerId, LocalDate date) {
        requireProvider(providerId);
        LocalDateTime dayStartLocal = date.atStartOfDay();
        Instant dayStart = dayStartLocal.atZone(timeZone).toInstant();
        Instant dayEnd = date.plusDays(1).atStartOfDay(timeZone).toInstant();

        List<ProviderAvailability> windows = availabilityRepository
                .findByProvider_IdAndDayOfWeekOrderByStartTimeAsc(providerId, date.getDayOfWeek());
        List<Appointment> booked = appointmentRepository
                .findByProvider_IdAndStatusAndStartsAtLessThanAndEndsAtGreaterThan(
                        providerId,
                        AppointmentStatus.SCHEDULED,
                        dayEnd,
                        dayStart
                );
        List<ProviderTimeOff> timeOff = timeOffRepository
                .findByProvider_IdAndStartsAtLessThanAndEndsAtGreaterThan(providerId, dayEnd, dayStart);

        List<AvailableSlotResponse> slots = new ArrayList<>();
        Instant now = Instant.now();
        for (ProviderAvailability window : windows) {
            LocalDateTime slotStart = LocalDateTime.of(date, window.getStartTime());
            LocalDateTime windowEnd = LocalDateTime.of(date, window.getEndTime());
            while (!slotStart.plus(slotDuration).isAfter(windowEnd)) {
                Instant startsAt = slotStart.atZone(timeZone).toInstant();
                Instant endsAt = slotStart.plus(slotDuration).atZone(timeZone).toInstant();
                if (startsAt.isAfter(now)
                        && !overlapsAppointments(booked, startsAt, endsAt)
                        && !overlapsTimeOff(timeOff, startsAt, endsAt)) {
                    slots.add(new AvailableSlotResponse(startsAt, endsAt));
                }
                slotStart = slotStart.plus(slotDuration);
            }
        }
        return slots;
    }

    private void validateAvailability(List<WeeklyAvailabilityWindowRequest> windows) {
        List<WeeklyAvailabilityWindowRequest> sorted = windows.stream()
                .sorted(Comparator.comparing(WeeklyAvailabilityWindowRequest::dayOfWeek)
                        .thenComparing(WeeklyAvailabilityWindowRequest::startTime))
                .toList();
        int slotSeconds = Math.toIntExact(slotDuration.getSeconds());
        for (int i = 0; i < sorted.size(); i++) {
            WeeklyAvailabilityWindowRequest current = sorted.get(i);
            if (!current.endTime().isAfter(current.startTime())) {
                throw new BadRequestException("Each availability window must end after it starts");
            }
            if (current.startTime().toSecondOfDay() % slotSeconds != 0
                    || current.endTime().toSecondOfDay() % slotSeconds != 0) {
                throw new BadRequestException("Availability boundaries must align to the appointment duration");
            }
            if (i > 0) {
                WeeklyAvailabilityWindowRequest previous = sorted.get(i - 1);
                if (current.dayOfWeek() == previous.dayOfWeek()
                        && current.startTime().isBefore(previous.endTime())) {
                    throw new BadRequestException("Availability windows for the same day must not overlap");
                }
            }
        }
    }

    private boolean overlapsAppointments(
            List<Appointment> appointments,
            Instant startsAt,
            Instant endsAt
    ) {
        return appointments.stream().anyMatch(appointment ->
                appointment.getStartsAt().isBefore(endsAt) && appointment.getEndsAt().isAfter(startsAt));
    }

    private boolean overlapsTimeOff(List<ProviderTimeOff> periods, Instant startsAt, Instant endsAt) {
        return periods.stream().anyMatch(period ->
                period.getStartsAt().isBefore(endsAt) && period.getEndsAt().isAfter(startsAt));
    }

    private Provider requireProvider(UUID providerId) {
        return providerRepository.findById(providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Provider not found"));
    }

    private Provider lockProvider(UUID providerId) {
        return providerRepository.findByIdForUpdate(providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Provider not found"));
    }
}
