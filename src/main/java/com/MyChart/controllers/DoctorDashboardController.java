package com.MyChart.controllers;

import com.MyChart.dto.CreateReviewItemRequest;
import com.MyChart.dto.DoctorDashboardResponse;
import com.MyChart.dto.PageResponse;
import com.MyChart.dto.ReviewItemResponse;
import com.MyChart.services.DoctorDashboardService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/dashboard")
@Profile({"local", "staging", "prod"})
public class DoctorDashboardController {
    private final DoctorDashboardService service;
    public DoctorDashboardController(DoctorDashboardService service) { this.service = service; }

    @GetMapping("/providers/{providerId}")
    public DoctorDashboardResponse overview(@PathVariable UUID providerId) { return service.overview(providerId); }

    @GetMapping("/providers/{providerId}/review-items")
    public PageResponse<ReviewItemResponse> list(@PathVariable UUID providerId,
            @RequestParam(defaultValue = "false") boolean reviewed,
            @RequestParam(defaultValue = "false") boolean highOnly,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
        return service.list(providerId, reviewed, highOnly, page, size);
    }

    @PostMapping("/providers/{providerId}/patients/{patientId}/review-items")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewItemResponse create(@PathVariable UUID providerId, @PathVariable UUID patientId,
            @Valid @RequestBody CreateReviewItemRequest request) {
        return service.create(providerId, patientId, request);
    }

    @PostMapping("/review-items/{itemId}/review")
    public ReviewItemResponse review(@PathVariable UUID itemId) { return service.review(itemId); }
}
