package com.MyChart.controllers;

import com.MyChart.dto.ClinicalRecordDtos.*;
import com.MyChart.services.ClinicalRecordService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/patients/{patientId}")
public class ClinicalRecordController {
    private final ClinicalRecordService service;

    public ClinicalRecordController(ClinicalRecordService service) {
        this.service = service;
    }

    @GetMapping("/allergies")
    public List<AllergyResponse> allergies(@PathVariable UUID patientId) {
        return service.allergies(patientId);
    }

    @PostMapping("/allergies")
    @ResponseStatus(HttpStatus.CREATED)
    public AllergyResponse recordAllergy(@PathVariable UUID patientId, @Valid @RequestBody RecordAllergyRequest request) {
        return service.recordAllergy(patientId, request);
    }

    @PutMapping("/allergies/{allergyId}/status")
    public AllergyResponse allergyStatus(@PathVariable UUID patientId, @PathVariable UUID allergyId,
                                         @Valid @RequestBody AllergyStatusRequest request) {
        return service.setAllergyStatus(patientId, allergyId, request);
    }

    @GetMapping("/conditions")
    public List<ConditionResponse> conditions(@PathVariable UUID patientId) {
        return service.conditions(patientId);
    }

    @PostMapping("/conditions")
    @ResponseStatus(HttpStatus.CREATED)
    public ConditionResponse recordCondition(@PathVariable UUID patientId, @Valid @RequestBody RecordConditionRequest request) {
        return service.recordCondition(patientId, request);
    }

    @PutMapping("/conditions/{conditionId}/status")
    public ConditionResponse conditionStatus(@PathVariable UUID patientId, @PathVariable UUID conditionId,
                                             @Valid @RequestBody ConditionStatusRequest request) {
        return service.setConditionStatus(patientId, conditionId, request);
    }

    @GetMapping("/medications")
    public List<MedicationResponse> medications(@PathVariable UUID patientId) {
        return service.medications(patientId);
    }

    @PostMapping("/medications")
    @ResponseStatus(HttpStatus.CREATED)
    public MedicationResponse prescribe(@PathVariable UUID patientId, @Valid @RequestBody PrescribeMedicationRequest request) {
        return service.prescribe(patientId, request);
    }

    @PutMapping("/medications/{medicationId}/status")
    public MedicationResponse medicationStatus(@PathVariable UUID patientId, @PathVariable UUID medicationId,
                                               @Valid @RequestBody MedicationStatusRequest request) {
        return service.setMedicationStatus(patientId, medicationId, request);
    }

    @PostMapping("/medications/{medicationId}/refill-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public RefillRequestResponse requestRefill(@PathVariable UUID patientId, @PathVariable UUID medicationId) {
        return service.requestRefill(patientId, medicationId);
    }

    @PutMapping("/refill-requests/{refillId}/decision")
    public RefillRequestResponse decideRefill(@PathVariable UUID patientId, @PathVariable UUID refillId,
                                              @Valid @RequestBody RefillDecisionRequest request) {
        return service.decideRefill(patientId, refillId, request);
    }

    @GetMapping("/refill-requests")
    public List<RefillRequestResponse> refillRequests(@PathVariable UUID patientId) {
        return service.refillRequests(patientId);
    }
}
