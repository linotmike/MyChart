package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.models.AccessAction;
import com.MyChart.dto.CreateEncounterRequest;
import com.MyChart.dto.EncounterResponse;
import com.MyChart.dto.PageResponse;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Encounter;
import com.MyChart.models.Patient;
import com.MyChart.repositories.EncounterRepository;
import com.MyChart.repositories.PatientRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.UUID;

@Service
@Transactional
public class EncounterService {

    private final EncounterRepository encounterRepository;
    private final PatientRepository patientRepository;

    public EncounterService(EncounterRepository encounterRepository, PatientRepository patientRepository) {
        this.encounterRepository = encounterRepository;
        this.patientRepository = patientRepository;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.ENCOUNTER_LIST, patient = "#patientId")
    public PageResponse<EncounterResponse> listPatientEncounters(UUID patientId, int page, int size) {
        if (!patientRepository.existsById(patientId)) {
            throw new ResourceNotFoundException("Patient not found");
        }
        Page<Encounter> encounters = encounterRepository.findByPatient_IdOrderByEncounterAtDesc(
                patientId,
                PageRequest.of(page, size)
        );
        return PageResponse.from(encounters, EncounterResponse::from);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.ENCOUNTER_VIEW, patient = "#patientId", resource = "#encounterId")
    public EncounterResponse getPatientEncounter(UUID patientId, UUID encounterId) {
        return encounterRepository.findByIdAndPatient_Id(encounterId, patientId)
                .map(EncounterResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found"));
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.ENCOUNTER_CREATE, patient = "#patientId", resource = "#result?.id()")
    public EncounterResponse createPatientEncounter(UUID patientId, CreateEncounterRequest request) {
        Patient patient = patientRepository.findById(patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        Encounter encounter = new Encounter();
        encounter.setPatient(patient);
        encounter.setEncounterAt(request.encounterAt());
        encounter.setVisitType(request.visitType().trim());
        encounter.setStatus(request.status());
        return EncounterResponse.from(encounterRepository.save(encounter));
    }
}
