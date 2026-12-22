package com.MyChart.controllers;

import com.MyChart.dto.AccessEventResponse;
import com.MyChart.dto.PageResponse;
import com.MyChart.services.AccessLogService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
@Validated
public class AccessLogController {
    private final AccessLogService service;

    public AccessLogController(AccessLogService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/patients/{patientId}/access-log")
    public PageResponse<AccessEventResponse> accessLog(
            @PathVariable UUID patientId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size
    ) {
        return service.forPatient(patientId, page, size);
    }
}
