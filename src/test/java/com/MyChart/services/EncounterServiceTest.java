package com.MyChart.services;

import com.MyChart.dto.CreateEncounterRequest;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Encounter;
import com.MyChart.models.EncounterStatus;
import com.MyChart.repositories.EncounterRepository;
import com.MyChart.repositories.PatientRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EncounterServiceTest {

    @Mock
    private EncounterRepository encounterRepository;

    @Mock
    private PatientRepository patientRepository;

    private EncounterService encounterService;

    @BeforeEach
    void setUp() {
        encounterService = new EncounterService(encounterRepository, patientRepository);
    }

    @Test
    void createEncounterRejectsUnknownPatient() {
        UUID patientId = UUID.randomUUID();
        when(patientRepository.findById(patientId)).thenReturn(Optional.empty());
        CreateEncounterRequest request = new CreateEncounterRequest(
                OffsetDateTime.parse("2026-11-17T09:30:00Z"),
                "Follow-up",
                EncounterStatus.SCHEDULED
        );

        assertThrows(
                ResourceNotFoundException.class,
                () -> encounterService.createPatientEncounter(patientId, request)
        );
        verify(encounterRepository, never()).save(any(Encounter.class));
    }

    @Test
    void listEncountersRejectsUnknownPatient() {
        UUID patientId = UUID.randomUUID();
        when(patientRepository.existsById(patientId)).thenReturn(false);

        assertThrows(
                ResourceNotFoundException.class,
                () -> encounterService.listPatientEncounters(patientId, 0, 20)
        );
        verify(encounterRepository, never()).findByPatient_IdOrderByEncounterAtDesc(any(), any());
    }
}
