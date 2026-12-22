package com.MyChart.controllers;

import com.MyChart.dto.ApplyProviderRequest;
import com.MyChart.dto.DenyProviderRequest;
import com.MyChart.dto.PageResponse;
import com.MyChart.dto.ProviderApplicationResponse;
import com.MyChart.dto.ProviderResponse;
import com.MyChart.models.ProviderApplicationStatus;
import com.MyChart.services.ProviderApplicationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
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
@RequestMapping("/api/v1/onboarding")
@Profile({"local", "staging", "prod"})
public class ProviderApplicationController {

    private final ProviderApplicationService service;

    public ProviderApplicationController(ProviderApplicationService service) {
        this.service = service;
    }

    @PostMapping("/provider-applications")
    @ResponseStatus(HttpStatus.CREATED)
    public ProviderApplicationResponse apply(@Valid @RequestBody ApplyProviderRequest request) {
        return service.apply(request);
    }

    @GetMapping("/provider-applications")
    public PageResponse<ProviderApplicationResponse> list(
            @RequestParam(defaultValue = "PENDING") ProviderApplicationStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return service.list(status, page, size);
    }

    @PostMapping("/provider-applications/{id}/approve")
    public ProviderApplicationResponse approve(@PathVariable UUID id, Authentication authentication) {
        return service.approve(id, authentication.getName());
    }

    @PostMapping("/provider-applications/{id}/deny")
    public ProviderApplicationResponse deny(
            @PathVariable UUID id, @Valid @RequestBody DenyProviderRequest request, Authentication authentication
    ) {
        return service.deny(id, authentication.getName(), request.reason());
    }

    @GetMapping("/provider")
    public ProviderResponse provider(Authentication authentication) {
        return service.currentProvider(authentication.getName());
    }
}
