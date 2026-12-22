package com.MyChart.controllers;

import com.MyChart.dto.CreateEncounterRequest;
import com.MyChart.dto.EncounterResponse;
import com.MyChart.dto.PageResponse;
import com.MyChart.services.EncounterService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/patients/{patientId}/encounters")
@Profile({"local", "staging", "prod"})
@Validated
public class EncounterController {

    private final EncounterService encounterService;

    public EncounterController(EncounterService encounterService) {
        this.encounterService = encounterService;
    }

    @GetMapping
    public PageResponse<EncounterResponse> listPatientEncounters(
            @PathVariable UUID patientId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return encounterService.listPatientEncounters(patientId, page, size);
    }

    @GetMapping("/{encounterId}")
    public EncounterResponse getPatientEncounter(
            @PathVariable UUID patientId,
            @PathVariable UUID encounterId
    ) {
        return encounterService.getPatientEncounter(patientId, encounterId);
    }

    @PostMapping
    public ResponseEntity<EncounterResponse> createPatientEncounter(
            @PathVariable UUID patientId,
            @Valid @RequestBody CreateEncounterRequest request
    ) {
        EncounterResponse response = encounterService.createPatientEncounter(patientId, request);
        return ResponseEntity.created(URI.create(
                "/api/v1/patients/" + patientId + "/encounters/" + response.id()
        )).body(response);
    }
}
