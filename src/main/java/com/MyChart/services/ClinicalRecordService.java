package com.MyChart.services;

import com.MyChart.connect.ConnectedRecords;
import com.MyChart.audit.Audited;
import com.MyChart.dto.ClinicalRecordDtos.*;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.*;
import com.MyChart.repositories.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Allergies, health issues (conditions) and medications on a patient's record.
 *
 * <p>Anyone who may read the patient (the patient, their providers, assigned staff) can read these.
 * Only providers with access can record or change them. Entries are never deleted: a mistake is
 * marked ENTERED_IN_ERROR and disappears from the lists, but stays in the database and the access log.
 */
@Service
@Transactional
public class ClinicalRecordService {
    private final com.MyChart.connect.FacilityRequestService facilityRequests;
    private final PatientRepository patients;
    private final AllergyRepository allergies;
    private final ConditionRepository conditions;
    private final MedicationRepository medications;
    private final RefillRequestRepository refills;
    private final Notifier notifier;
    private final ClinicalAccess access;

    public ClinicalRecordService(PatientRepository patients, AllergyRepository allergies, ConditionRepository conditions,
                                 MedicationRepository medications, RefillRequestRepository refills, ClinicalAccess access,
                                 Notifier notifier,
                                 com.MyChart.connect.FacilityRequestService facilityRequests) {
        this.facilityRequests = facilityRequests;
        this.patients = patients;
        this.allergies = allergies;
        this.conditions = conditions;
        this.medications = medications;
        this.refills = refills;
        this.notifier = notifier;
        this.access = access;
    }

    /* Allergies */

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.ALLERGY_LIST, patient = "#patientId")
    public List<AllergyResponse> allergies(UUID patientId) {
        return allergies.findByPatient_IdAndStatusOrderBySubstanceAsc(patientId, AllergyStatus.ACTIVE).stream()
                .map(AllergyResponse::from).toList();
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.ALLERGY_RECORD, patient = "#patientId", resource = "#result?.id()")
    public AllergyResponse recordAllergy(UUID patientId, RecordAllergyRequest request) {
        String substance = request.substance().trim();
        if (allergies.existsByPatient_IdAndStatusAndSubstanceIgnoreCase(patientId, AllergyStatus.ACTIVE, substance)) {
            throw new ConflictException("This allergy is already on the patient's record");
        }
        Allergy allergy = new Allergy();
        allergy.setPatient(patient(patientId));
        allergy.setSubstance(substance);
        allergy.setReaction(optional(request.reaction()));
        allergy.setSeverity(request.severity());
        allergy.setRecordedBy(access.currentProvider());
        return AllergyResponse.from(allergies.save(allergy));
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.ALLERGY_UPDATE, patient = "#patientId", resource = "#allergyId")
    public AllergyResponse setAllergyStatus(UUID patientId, UUID allergyId, AllergyStatusRequest request) {
        Allergy allergy = allergies.findByIdAndPatient_Id(allergyId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Allergy not found"));
        ConnectedRecords.requireLocal(allergy.getSourceFacility());
        if (allergy.getStatus() == AllergyStatus.ENTERED_IN_ERROR) {
            throw new BadRequestException("An entry marked as entered in error cannot be changed");
        }
        allergy.setStatus(request.status());
        return AllergyResponse.from(allergy);
    }

    /* Conditions */

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.CONDITION_LIST, patient = "#patientId")
    public List<ConditionResponse> conditions(UUID patientId) {
        return conditions.findByPatient_IdAndStatusInOrderByRecordedAtDesc(patientId,
                EnumSet.of(ConditionStatus.ACTIVE, ConditionStatus.RESOLVED)).stream().map(ConditionResponse::from).toList();
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.CONDITION_RECORD, patient = "#patientId", resource = "#result?.id()")
    public ConditionResponse recordCondition(UUID patientId, RecordConditionRequest request) {
        Condition condition = new Condition();
        condition.setPatient(patient(patientId));
        condition.setName(request.name().trim());
        String code = optional(request.icd10Code());
        condition.setIcd10Code(code == null ? null : code.toUpperCase(Locale.ROOT));
        condition.setOnsetDate(request.onsetDate());
        condition.setRecordedBy(access.currentProvider());
        return ConditionResponse.from(conditions.save(condition));
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.CONDITION_UPDATE, patient = "#patientId", resource = "#conditionId")
    public ConditionResponse setConditionStatus(UUID patientId, UUID conditionId, ConditionStatusRequest request) {
        Condition condition = conditions.findByIdAndPatient_Id(conditionId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Condition not found"));
        ConnectedRecords.requireLocal(condition.getSourceFacility());
        if (condition.getStatus() == ConditionStatus.ENTERED_IN_ERROR) {
            throw new BadRequestException("An entry marked as entered in error cannot be changed");
        }
        condition.setStatus(request.status());
        return ConditionResponse.from(condition);
    }

    /* Medications */

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.MEDICATION_LIST, patient = "#patientId")
    public List<MedicationResponse> medications(UUID patientId) {
        return medications.findByPatient_IdAndStatusInOrderByStartedOnDesc(patientId, EnumSet.of(MedicationStatus.ACTIVE))
                .stream().map(this::medicationResponse).toList();
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.MEDICATION_PRESCRIBE, patient = "#patientId", resource = "#result?.id()")
    public MedicationResponse prescribe(UUID patientId, PrescribeMedicationRequest request) {
        Medication medication = new Medication();
        medication.setPatient(patient(patientId));
        medication.setName(request.name().trim());
        medication.setDose(request.dose().trim());
        medication.setInstructions(request.instructions().trim());
        medication.setStartedOn(request.startedOn());
        medication.setRefillsLeft(request.refills());
        medication.setPrescribedBy(access.currentProvider());
        return MedicationResponse.from(medications.save(medication), false);
    }

    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.MEDICATION_UPDATE, patient = "#patientId", resource = "#medicationId")
    public MedicationResponse setMedicationStatus(UUID patientId, UUID medicationId, MedicationStatusRequest request) {
        Medication medication = medication(patientId, medicationId);
        ConnectedRecords.requireLocal(medication.getSourceFacility());
        if (medication.getStatus() == MedicationStatus.ENTERED_IN_ERROR) {
            throw new BadRequestException("An entry marked as entered in error cannot be changed");
        }
        medication.setStatus(request.status());
        return medicationResponse(medication);
    }

    /* Refill requests */

    /** Only the patient (or a family member with access to their portal) asks for a refill. */
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    @Audited(value = AccessAction.REFILL_REQUEST, patient = "#patientId", resource = "#medicationId")
    public RefillRequestResponse requestRefill(UUID patientId, UUID medicationId) {
        Medication medication = medication(patientId, medicationId);
        if (medication.getStatus() != MedicationStatus.ACTIVE) {
            throw new BadRequestException("Only current medications can be refilled");
        }

        if (refills.existsByMedication_IdAndStatus(medicationId, RefillStatus.PENDING)) {
            throw new ConflictException("A refill for this medication is already waiting for your doctor");
        }
        UUID accountId = access.currentAccount().getId();
        RefillRequest refill = refills.save(new RefillRequest(medication, accountId));
        // A medicine prescribed in a connected facility's EMR is refilled there: the request goes to that EMR.
        if (medication.isImported()) facilityRequests.refill(medication, refill, accountId);
        return RefillRequestResponse.from(refill);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.REFILL_LIST, patient = "#patientId")
    public List<RefillRequestResponse> refillRequests(UUID patientId) {
        return refills.findByPatientIdOrderByRequestedAtDesc(patientId).stream().map(RefillRequestResponse::from).toList();
    }

    /**
     * A provider with access answers a pending request. Approving uses one of the prescription's refills;
     * when none are left the provider must prescribe a renewal instead. A denial must explain why.
     */
    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    @Audited(value = AccessAction.REFILL_DECIDE, patient = "#patientId", resource = "#refillId")
    public RefillRequestResponse decideRefill(UUID patientId, UUID refillId, RefillDecisionRequest request) {
        UUID medicationId = refills.findMedicationId(refillId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Refill request not found"));
        // All refill creation, decisions and medication status changes serialize on the medication first.
        Medication medication = medication(patientId, medicationId);
        RefillRequest refill = refills.findForUpdate(refillId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Refill request not found"));
        if (refill.getStatus() != RefillStatus.PENDING) throw new ConflictException("This refill request was already answered");
        if (refill.getMedication().isImported()) {
            throw new BadRequestException(refill.getMedication().getSourceFacility().getName() + " answers this request in its own system.");
        }
        String note = optional(request.note());
        switch (request.decision()) {
            case APPROVED -> {
                if (medication.getStatus() != MedicationStatus.ACTIVE) {
                    throw new BadRequestException("This medication is no longer active. Deny the request with a note.");
                }
                if (medication.getRefillsLeft() <= 0) {
                    throw new BadRequestException("No refills remain on this prescription. Prescribe a renewal instead.");
                }
                medication.setRefillsLeft(medication.getRefillsLeft() - 1);
            }
            case DENIED -> {
                if (note == null) throw new BadRequestException("Tell the patient why the refill was denied");
            }
            default -> throw new BadRequestException("Choose approve or deny");
        }
        refill.decide(request.decision(), access.currentProvider(), note, java.time.Instant.now());
        notifier.patient(medication.getPatient(), "Your refill request was answered",
                "Your doctor answered your refill request.", "medications");
        return RefillRequestResponse.from(refill);
    }

    /** The signed-in provider's queue: pending requests from all of their patients, oldest first. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PROVIDER')")
    @Audited(AccessAction.REFILL_INBOX)
    public List<RefillRequestResponse> refillInbox() {
        return refills.pendingFor(access.currentProvider().getId()).stream().map(RefillRequestResponse::from).toList();
    }

    private MedicationResponse medicationResponse(Medication medication) {
        return MedicationResponse.from(medication, refills.existsByMedication_IdAndStatus(medication.getId(), RefillStatus.PENDING));
    }

    private Medication medication(UUID patientId, UUID medicationId) {
        return medications.findForUpdate(medicationId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Medication not found"));
    }

    private Patient patient(UUID id) {
        return patients.findById(id).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
