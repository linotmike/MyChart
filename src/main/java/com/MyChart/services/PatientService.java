package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.models.AccessAction;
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
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.UUID;

@Service
@Transactional
public class PatientService {

    private final PatientRepository patientRepository;
    private final ClinicalAccess access;

    public PatientService(PatientRepository patientRepository, ClinicalAccess access) {
        this.patientRepository = patientRepository;
        this.access = access;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('PROVIDER','STAFF','PATIENT')")
    @Audited(AccessAction.PATIENT_LIST)
    public PageResponse<PatientResponse> listPatients(int page, int size) {
        Page<Patient> patients = patientRepository.findVisible(access.currentAccount().getId(),
                PageRequest.of(page, size, Sort.by("familyName", "givenName"))
        );
        return PageResponse.from(patients, PatientResponse::from);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#id)")
    @Audited(value = AccessAction.PATIENT_VIEW, patient = "#id")
    public PatientResponse getPatient(UUID id) {
        return patientRepository.findById(id)
                .map(PatientResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    @PreAuthorize("hasRole('PROVIDER')")
    @Audited(value = AccessAction.PATIENT_CREATE, patient = "#result?.id()")
    public PatientResponse createPatient(CreatePatientRequest request) {
        Patient patient = new Patient();
        patient.setOwner(access.currentProvider());
        patient.setGivenName(request.givenName().trim());
        patient.setFamilyName(request.familyName().trim());
        patient.setDateOfBirth(request.dateOfBirth());
        return PatientResponse.from(patientRepository.save(patient));
    }
}
