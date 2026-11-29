package com.MyChart.services;

import com.MyChart.dto.CreatePatientRequest;
import com.MyChart.dto.PageResponse;
import com.MyChart.dto.PatientResponse;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Patient;
import com.MyChart.repositories.PatientRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@Transactional
public class PatientService {

    private final PatientRepository patientRepository;

    public PatientService(PatientRepository patientRepository) {
        this.patientRepository = patientRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<PatientResponse> listPatients(int page, int size) {
        Page<Patient> patients = patientRepository.findAll(
                PageRequest.of(page, size, Sort.by("familyName", "givenName"))
        );
        return PageResponse.from(patients, PatientResponse::from);
    }

    @Transactional(readOnly = true)
    public PatientResponse getPatient(UUID id) {
        return patientRepository.findById(id)
                .map(PatientResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    public PatientResponse createPatient(CreatePatientRequest request) {
        Patient patient = new Patient();
        patient.setGivenName(request.givenName().trim());
        patient.setFamilyName(request.familyName().trim());
        patient.setDateOfBirth(request.dateOfBirth());
        return PatientResponse.from(patientRepository.save(patient));
    }
}
