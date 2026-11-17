package com.MyChart.encounter;

import com.MyChart.common.PageResponse;
import com.MyChart.common.ResourceNotFoundException;
import com.MyChart.patient.Patient;
import com.MyChart.patient.PatientRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    public EncounterResponse getPatientEncounter(UUID patientId, UUID encounterId) {
        return encounterRepository.findByIdAndPatient_Id(encounterId, patientId)
                .map(EncounterResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found"));
    }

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
