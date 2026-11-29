package com.MyChart.services;

import com.MyChart.dto.AvailableSlotResponse;
import com.MyChart.dto.ReplaceAvailabilityRequest;
import com.MyChart.dto.WeeklyAvailabilityWindowRequest;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.models.Provider;
import com.MyChart.models.ProviderAvailability;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.ProviderAvailabilityRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.repositories.ProviderTimeOffRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProviderServiceTest {

    @Mock
    private ProviderRepository providerRepository;

    @Mock
    private ProviderAvailabilityRepository availabilityRepository;

    @Mock
    private ProviderTimeOffRepository timeOffRepository;

    @Mock
    private AppointmentRepository appointmentRepository;

    private ProviderService providerService;

    @BeforeEach
    void setUp() {
        providerService = new ProviderService(
                providerRepository,
                availabilityRepository,
                timeOffRepository,
                appointmentRepository,
                "Africa/Addis_Ababa",
                30
        );
    }

    @Test
    void availableSlotsAreGeneratedInEthiopiaTime() {
        UUID providerId = UUID.randomUUID();
        LocalDate date = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).plusDays(2);
        Provider provider = new Provider();
        when(providerRepository.findById(providerId)).thenReturn(Optional.of(provider));
        when(availabilityRepository.findByProvider_IdAndDayOfWeekOrderByStartTimeAsc(
                providerId, date.getDayOfWeek()
        )).thenReturn(List.of(new ProviderAvailability(
                provider,
                date.getDayOfWeek(),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0)
        )));
        when(appointmentRepository.findByProvider_IdAndStatusAndStartsAtLessThanAndEndsAtGreaterThan(
                providerId,
                AppointmentStatus.SCHEDULED,
                date.plusDays(1).atStartOfDay(ZoneId.of("Africa/Addis_Ababa")).toInstant(),
                date.atStartOfDay(ZoneId.of("Africa/Addis_Ababa")).toInstant()
        )).thenReturn(List.of());
        when(timeOffRepository.findByProvider_IdAndStartsAtLessThanAndEndsAtGreaterThan(
                providerId,
                date.plusDays(1).atStartOfDay(ZoneId.of("Africa/Addis_Ababa")).toInstant(),
                date.atStartOfDay(ZoneId.of("Africa/Addis_Ababa")).toInstant()
        )).thenReturn(List.of());

        List<AvailableSlotResponse> slots = providerService.getAvailableSlots(providerId, date);

        assertEquals(2, slots.size());
        assertEquals(
                LocalTime.of(9, 0),
                slots.get(0).startsAt().atZone(ZoneId.of("Africa/Addis_Ababa")).toLocalTime()
        );
        assertEquals(
                LocalTime.of(9, 30),
                slots.get(1).startsAt().atZone(ZoneId.of("Africa/Addis_Ababa")).toLocalTime()
        );
    }

    @Test
    void replacementRejectsOverlappingAvailabilityWindows() {
        UUID providerId = UUID.randomUUID();
        when(providerRepository.findByIdForUpdate(providerId)).thenReturn(Optional.of(new Provider()));
        ReplaceAvailabilityRequest request = new ReplaceAvailabilityRequest(List.of(
                new WeeklyAvailabilityWindowRequest(
                        DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(11, 0)
                ),
                new WeeklyAvailabilityWindowRequest(
                        DayOfWeek.MONDAY, LocalTime.of(10, 30), LocalTime.of(12, 0)
                )
        ));

        assertThrows(BadRequestException.class, () -> providerService.replaceAvailability(providerId, request));
        verify(availabilityRepository, never()).deleteByProvider_Id(providerId);
    }
}
