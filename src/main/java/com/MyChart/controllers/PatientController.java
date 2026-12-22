package com.MyChart.controllers;

import com.MyChart.dto.CreatePatientRequest;
import com.MyChart.dto.PageResponse;
import com.MyChart.dto.PatientResponse;
import com.MyChart.dto.UpdatePatientIdentifiersRequest;
import com.MyChart.services.PatientService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/patients")
@Profile({"local", "staging", "prod"})
@Validated
public class PatientController {

    private final PatientService patientService;

    public PatientController(PatientService patientService) {
        this.patientService = patientService;
    }

    @GetMapping
    public PageResponse<PatientResponse> listPatients(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return patientService.listPatients(page, size);
    }

    @GetMapping("/{id}")
    public PatientResponse getPatient(@PathVariable UUID id) {
        return patientService.getPatient(id);
    }

    @PostMapping
    public ResponseEntity<PatientResponse> createPatient(@Valid @RequestBody CreatePatientRequest request) {
        PatientResponse response = patientService.createPatient(request);
        return ResponseEntity.created(URI.create("/api/v1/patients/" + response.id())).body(response);
    }

    @PutMapping("/{id}/identifiers")
    public PatientResponse updateIdentifiers(
            @PathVariable UUID id, @Valid @RequestBody UpdatePatientIdentifiersRequest request
    ) {
        return patientService.updateIdentifiers(id, request);
    }
}
