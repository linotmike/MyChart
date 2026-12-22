package com.MyChart.controllers;

import com.MyChart.dto.FacilityDetailResponse;
import com.MyChart.dto.FacilityRequest;
import com.MyChart.dto.FacilityResponse;
import com.MyChart.dto.PageResponse;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.FacilityType;
import com.MyChart.services.FacilityService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
@Validated
public class FacilityController {
    private final FacilityService service;

    public FacilityController(FacilityService service) {
        this.service = service;
    }

    // Search and view: any signed-in user.

    @GetMapping("/api/v1/facilities")
    public PageResponse<FacilityResponse> search(
            @RequestParam(required = false) @Size(max = 160) String q,
            @RequestParam(required = false) FacilityType type,
            @RequestParam(required = false) @Size(max = 80) String city,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return service.search(q, type, city, page, size);
    }

    @GetMapping("/api/v1/facilities/{id}")
    public FacilityDetailResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    // Management: platform administrators.

    @GetMapping("/api/v1/admin/facilities")
    public PageResponse<FacilityResponse> adminList(
            @RequestParam(required = false) FacilityStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return service.adminList(status, page, size);
    }

    @PostMapping("/api/v1/admin/facilities")
    @ResponseStatus(HttpStatus.CREATED)
    public FacilityResponse create(@Valid @RequestBody FacilityRequest request) {
        return service.create(request);
    }

    @PutMapping("/api/v1/admin/facilities/{id}")
    public FacilityResponse update(@PathVariable UUID id, @Valid @RequestBody FacilityRequest request) {
        return service.update(id, request);
    }

    @PostMapping("/api/v1/admin/facilities/{id}/suspend")
    public FacilityResponse suspend(@PathVariable UUID id) {
        return service.setStatus(id, FacilityStatus.SUSPENDED);
    }

    @PostMapping("/api/v1/admin/facilities/{id}/activate")
    public FacilityResponse activate(@PathVariable UUID id) {
        return service.setStatus(id, FacilityStatus.ACTIVE);
    }

    @PutMapping("/api/v1/admin/facilities/{id}/providers/{providerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void affiliate(@PathVariable UUID id, @PathVariable UUID providerId) {
        service.affiliate(id, providerId);
    }

    @DeleteMapping("/api/v1/admin/facilities/{id}/providers/{providerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unaffiliate(@PathVariable UUID id, @PathVariable UUID providerId) {
        service.unaffiliate(id, providerId);
    }
}
