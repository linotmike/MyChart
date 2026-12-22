package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.models.AccessAction;
import com.MyChart.dto.CreatePatientRequest;
import com.MyChart.dto.PageResponse;
import com.MyChart.dto.PatientResponse;
import com.MyChart.dto.UpdatePatientIdentifiersRequest;
import com.MyChart.exceptions.DuplicatePatientException;
import com.MyChart.utils.PatientIdentifiers;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Patient;
import com.MyChart.models.AccountRole;
import com.MyChart.repositories.PatientRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.UUID;
import java.util.Locale;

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
    @PreAuthorize("hasAnyRole('PROVIDER','STAFF','PATIENT') and (#providerId == null or @clinicalAccess.canManageProvider(#providerId))")
    @Audited(AccessAction.PATIENT_LIST)
    public PageResponse<PatientResponse> listPatients(int page, int size, String search, UUID providerId) {
        var account = access.currentAccount();
        String normalized = search.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]", "");
        String phoneSearch = normalized.matches("0[79][0-9]*") ? "+251" + normalized.substring(1) : normalized;
        Page<Patient> patients = patientRepository.searchVisible(account.getId(), normalized, phoneSearch,
                providerId, account.getRole() == AccountRole.STAFF,
                PageRequest.of(page, size, Sort.by("familyName", "givenName", "id")));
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
        String nationalId = PatientIdentifiers.nationalId(request.nationalId());
        String phoneNumber = PatientIdentifiers.phoneNumber(request.phoneNumber());
        if (nationalId != null && patientRepository.existsByNationalId(nationalId)) {
            throw DuplicatePatientException.nationalIdTaken();
        }
        if (phoneNumber != null && !Boolean.TRUE.equals(request.acknowledgePossibleDuplicate())
                && patientRepository.existsByPhoneNumberAndDateOfBirth(phoneNumber, request.dateOfBirth())) {
            throw new DuplicatePatientException(DuplicatePatientException.POSSIBLE_DUPLICATE,
                    "A patient with this phone number and date of birth is already registered. "
                            + "Confirm this is a different person to continue.");
        }
        Patient patient = new Patient();
        patient.setOwner(access.currentProvider());
        patient.setGivenName(request.givenName().trim());
        patient.setFamilyName(request.familyName().trim());
        patient.setDateOfBirth(request.dateOfBirth());
        patient.setNationalId(nationalId);
        patient.setPhoneNumber(phoneNumber);
        return PatientResponse.from(patientRepository.save(patient));
    }

    @PreAuthorize("@clinicalAccess.canManageIdentity(#id)")
    @Audited(value = AccessAction.PATIENT_IDENTIFIERS_UPDATE, patient = "#id")
    public PatientResponse updateIdentifiers(UUID id, UpdatePatientIdentifiersRequest request) {
        Patient patient = patientRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        String nationalId = PatientIdentifiers.nationalId(request.nationalId());
        if (nationalId != null && patientRepository.existsByNationalIdAndIdNot(nationalId, id)) {
            throw DuplicatePatientException.nationalIdTaken();
        }
        patient.setNationalId(nationalId);
        String phone = PatientIdentifiers.phoneNumber(request.phoneNumber());
        // Consent to texts was given for a particular number.
        if (!java.util.Objects.equals(phone, patient.getPhoneNumber())) patient.setSmsOptIn(false, null);
        patient.setPhoneNumber(phone);
        return PatientResponse.from(patientRepository.save(patient));
    }
}
