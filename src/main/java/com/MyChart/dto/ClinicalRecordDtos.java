package com.MyChart.dto;

import com.MyChart.models.*;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/** Requests and responses for allergies, conditions, medications and refill requests. */
public final class ClinicalRecordDtos {
    private ClinicalRecordDtos() {}

    public record RecordAllergyRequest(
            @NotBlank @Size(max = 120) String substance,
            @Size(max = 200) String reaction,
            @NotNull AllergySeverity severity) {}

    public record RecordConditionRequest(
            @NotBlank @Size(max = 200) String name,
            @Pattern(regexp = "^$|^[A-Za-z][0-9][0-9A-Za-z](\\.[0-9A-Za-z]{1,4})?$", message = "must be an ICD-10 code such as I10 or E11.9")
            String icd10Code,
            @PastOrPresent LocalDate onsetDate) {}

    public record PrescribeMedicationRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 80) String dose,
            @NotBlank @Size(max = 300) String instructions,
            @NotNull LocalDate startedOn,
            @Min(0) @Max(12) int refills) {}

    public record AllergyStatusRequest(@NotNull AllergyStatus status) {}

    public record ConditionStatusRequest(@NotNull ConditionStatus status) {}

    public record MedicationStatusRequest(@NotNull MedicationStatus status) {}

    public record AllergyResponse(UUID id, String substance, String reaction, AllergySeverity severity,
                                  AllergyStatus status, String recordedBy, Instant recordedAt, String source) {
        public static AllergyResponse from(Allergy allergy) {
            return new AllergyResponse(allergy.getId(), allergy.getSubstance(), allergy.getReaction(), allergy.getSeverity(),
                    allergy.getStatus(), providerName(allergy.getRecordedBy()), allergy.getRecordedAt(), sourceName(allergy.getSourceFacility()));
        }
    }

    /** {@code since} is the onset date when known, otherwise the date it was recorded. */
    public record ConditionResponse(UUID id, String name, String icd10Code, LocalDate since, ConditionStatus status,
                                    String recordedBy, String source) {
        public static ConditionResponse from(Condition condition) {
            LocalDate since = condition.getOnsetDate() != null ? condition.getOnsetDate()
                    : LocalDate.ofInstant(condition.getRecordedAt(), ZoneOffset.ofHours(3));
            return new ConditionResponse(condition.getId(), condition.getName(), condition.getIcd10Code(), since,
                    condition.getStatus(), providerName(condition.getRecordedBy()), sourceName(condition.getSourceFacility()));
        }
    }

    public record MedicationResponse(UUID id, String name, String dose, String instructions, String prescribedBy,
                                     LocalDate startedOn, int refillsLeft, MedicationStatus status, boolean refillPending,
                                     String source, boolean refillAllowed) {
        public static MedicationResponse from(Medication medication, boolean refillPending) {
            var facility = medication.getSourceFacility();
            return new MedicationResponse(medication.getId(), medication.getName(), medication.getDose(),
                    medication.getInstructions(), providerName(medication.getPrescribedBy()), medication.getStartedOn(),
                    medication.getRefillsLeft(), medication.getStatus(), refillPending, sourceName(facility),
                    facility == null || facility.isOperational()
                            && facility.getCapabilities().refills() == com.MyChart.models.WorkflowAuthority.EXTERNAL);
        }
    }

    public record RefillRequestResponse(UUID id, UUID medicationId, String medicationName, String dose,
                                        int refillsLeft, UUID patientId, String patientName, RefillStatus status,
                                        Instant requestedAt, Instant decidedAt, String decidedBy, String decisionNote) {
        public static RefillRequestResponse from(RefillRequest request) {
            var medication = request.getMedication();
            var patient = medication.getPatient();
            return new RefillRequestResponse(request.getId(), medication.getId(), medication.getName(), medication.getDose(),
                    medication.getRefillsLeft(), patient.getId(), patient.getGivenName() + " " + patient.getFamilyName(),
                    request.getStatus(), request.getRequestedAt(), request.getDecidedAt(),
                    providerName(request.getDecidedBy()), request.getDecisionNote());
        }
    }

    /** A provider's answer. A denial must say why, because the patient sees the note. */
    public record RefillDecisionRequest(
            @jakarta.validation.constraints.NotNull RefillStatus decision,
            @jakarta.validation.constraints.Size(max = 500) String note) {
    }

    private static String providerName(Provider provider) {
        return provider == null ? null : provider.getDisplayName();
    }

    /** The facility whose own record system an entry came from, or null for entries made in MyChart. */
    public static String sourceName(com.MyChart.models.Facility facility) {
        return facility == null ? null : facility.getName();
    }
}
