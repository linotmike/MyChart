package com.MyChart.controllers;

import com.MyChart.dto.LabResultDtos.LabResultResponse;
import com.MyChart.dto.LabResultDtos.RecordResultRequest;
import com.MyChart.dto.LabResultDtos.ReleaseRequest;
import com.MyChart.dto.LabResultDtos.ResultStatusRequest;
import com.MyChart.services.LabResultService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/patients/{patientId}/results")
public class LabResultController {
    private final LabResultService service;

    public LabResultController(LabResultService service) {
        this.service = service;
    }

    @GetMapping
    public List<LabResultResponse> list(@PathVariable UUID patientId) {
        return service.list(patientId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LabResultResponse record(@PathVariable UUID patientId, @Valid @RequestBody RecordResultRequest request) {
        return service.record(patientId, request);
    }

    @GetMapping("/{resultId}")
    public LabResultResponse view(@PathVariable UUID patientId, @PathVariable UUID resultId) {
        return service.view(patientId, resultId);
    }

    @PutMapping("/{resultId}/release")
    public LabResultResponse release(@PathVariable UUID patientId, @PathVariable UUID resultId,
                                     @Valid @RequestBody(required = false) ReleaseRequest request) {
        return service.release(patientId, resultId, request == null ? new ReleaseRequest(null) : request);
    }

    @PutMapping("/{resultId}/status")
    public LabResultResponse status(@PathVariable UUID patientId, @PathVariable UUID resultId,
                                    @Valid @RequestBody ResultStatusRequest request) {
        return service.setStatus(patientId, resultId, request);
    }
}
