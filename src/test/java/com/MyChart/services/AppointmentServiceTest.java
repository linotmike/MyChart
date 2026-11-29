package com.MyChart.services;

import com.MyChart.dto.AppointmentResponse;
import com.MyChart.dto.BookAppointmentRequest;
import com.MyChart.exceptions.SlotUnavailableException;
import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import com.MyChart.models.ProviderAvailability;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.ProviderAvailabilityRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.repositories.ProviderTimeOffRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppointmentServiceTest {

    @Mock
    private AppointmentRepository appointmentRepository;

    @Mock
    private PatientRepository patientRepository;

    @Mock
    private ProviderRepository providerRepository;

    @Mock
    private ProviderAvailabilityRepository availabilityRepository;

    @Mock
    private ProviderTimeOffRepository timeOffRepository;
    @Mock
    private ClinicalAccess access;

    private AppointmentService appointmentService;

    @BeforeEach
    void setUp() {
        appointmentService = new AppointmentService(
                appointmentRepository,
                patientRepository,
                providerRepository,
                availabilityRepository,
                timeOffRepository,
                access,
                "Africa/Addis_Ababa",
                30
        );
    }

    @Test
    void bookingRejectsARequestedTimeOutsideProviderAvailability() {
        UUID patientId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        Patient patient = org.mockito.Mockito.mock(Patient.class);
        Provider provider = org.mockito.Mockito.mock(Provider.class);
        LocalDate date = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).plusDays(2);
        var startsAt = LocalDateTime.of(date, LocalTime.of(13, 0))
                .atZone(ZoneId.of("Africa/Addis_Ababa"))
                .toInstant();

        when(patientRepository.findById(patientId)).thenReturn(Optional.of(patient));
        when(providerRepository.findByIdForUpdate(providerId)).thenReturn(Optional.of(provider));
        when(provider.getId()).thenReturn(providerId);
        when(availabilityRepository.findByProvider_IdAndDayOfWeekOrderByStartTimeAsc(
                providerId, date.getDayOfWeek()
        )).thenReturn(List.of(new ProviderAvailability(
                provider,
                date.getDayOfWeek(),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0)
        )));

        assertThrows(
                SlotUnavailableException.class,
                () -> appointmentService.book(patientId, new BookAppointmentRequest(providerId, startsAt))
        );
        verify(appointmentRepository, never()).save(any(Appointment.class));
    }

    @Test
    void bookingRejectsAProviderWithAnExistingAppointmentAtThatTime() {
        UUID patientId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        Patient patient = org.mockito.Mockito.mock(Patient.class);
        Provider provider = org.mockito.Mockito.mock(Provider.class);
        LocalDate date = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).plusDays(2);
        var startsAt = LocalDateTime.of(date, LocalTime.of(9, 0))
                .atZone(ZoneId.of("Africa/Addis_Ababa"))
                .toInstant();

        when(patientRepository.findById(patientId)).thenReturn(Optional.of(patient));
        when(providerRepository.findByIdForUpdate(providerId)).thenReturn(Optional.of(provider));
        when(provider.getId()).thenReturn(providerId);
        when(availabilityRepository.findByProvider_IdAndDayOfWeekOrderByStartTimeAsc(
                providerId, date.getDayOfWeek()
        )).thenReturn(List.of(new ProviderAvailability(
                provider,
                date.getDayOfWeek(),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0)
        )));
        when(timeOffRepository.findByProvider_IdAndStartsAtLessThanAndEndsAtGreaterThan(
                providerId,
                startsAt.plusSeconds(1800),
                startsAt
        )).thenReturn(List.of());
        when(appointmentRepository.existsScheduledOverlap(providerId, startsAt, startsAt.plusSeconds(1800)))
                .thenReturn(true);

        assertThrows(
                SlotUnavailableException.class,
                () -> appointmentService.book(patientId, new BookAppointmentRequest(providerId, startsAt))
        );
        verify(appointmentRepository, never()).save(any(Appointment.class));
    }

    @Test
    void bookingCreatesAppointmentForAValidOpenSlot() {
        UUID patientId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        Patient patient = org.mockito.Mockito.mock(Patient.class);
        Provider provider = org.mockito.Mockito.mock(Provider.class);
        LocalDate date = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).plusDays(2);
        var startsAt = LocalDateTime.of(date, LocalTime.of(9, 0))
                .atZone(ZoneId.of("Africa/Addis_Ababa"))
                .toInstant();

        when(patientRepository.findById(patientId)).thenReturn(Optional.of(patient));
        when(providerRepository.findByIdForUpdate(providerId)).thenReturn(Optional.of(provider));
        when(provider.getId()).thenReturn(providerId);
        when(provider.getDisplayName()).thenReturn("Dr. Example");
        when(availabilityRepository.findByProvider_IdAndDayOfWeekOrderByStartTimeAsc(
                providerId, date.getDayOfWeek()
        )).thenReturn(List.of(new ProviderAvailability(
                provider,
                date.getDayOfWeek(),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0)
        )));
        when(timeOffRepository.findByProvider_IdAndStartsAtLessThanAndEndsAtGreaterThan(
                providerId,
                startsAt.plusSeconds(1800),
                startsAt
        )).thenReturn(List.of());
        when(appointmentRepository.existsScheduledOverlap(providerId, startsAt, startsAt.plusSeconds(1800)))
                .thenReturn(false);
        when(appointmentRepository.save(any(Appointment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        AppointmentResponse response = appointmentService.book(
                patientId,
                new BookAppointmentRequest(providerId, startsAt)
        );

        assertNotNull(response);
        assertEquals(providerId, response.providerId());
        assertEquals(startsAt, response.startsAt());
        assertEquals(startsAt.plusSeconds(1800), response.endsAt());
        assertEquals(AppointmentStatus.SCHEDULED, response.status());
        verify(appointmentRepository).save(any(Appointment.class));
    }
}
