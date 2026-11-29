package com.MyChart.services;

import com.MyChart.dto.CreatePatientRequest;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Patient;
import com.MyChart.repositories.PatientRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PatientServiceTest {

    @Mock
    private PatientRepository patientRepository;
    @Mock
    private ClinicalAccess access;

    private PatientService patientService;

    @BeforeEach
    void setUp() {
        patientService = new PatientService(patientRepository, access);
    }

    @Test
    void createPatientTrimsNamesBeforeSaving() {
        when(patientRepository.save(any(Patient.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        patientService.createPatient(new CreatePatientRequest(" Alex ", " Example ", LocalDate.of(1990, 1, 15)));

        ArgumentCaptor<Patient> captor = ArgumentCaptor.forClass(Patient.class);
        verify(patientRepository).save(captor.capture());
        assertEquals("Alex", captor.getValue().getGivenName());
        assertEquals("Example", captor.getValue().getFamilyName());
        assertEquals(LocalDate.of(1990, 1, 15), captor.getValue().getDateOfBirth());
    }

    @Test
    void getPatientReturnsNotFoundWhenPatientDoesNotExist() {
        UUID patientId = UUID.randomUUID();
        when(patientRepository.findById(patientId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> patientService.getPatient(patientId));
    }
}
