package com.MyChart.controllers;

import com.MyChart.dto.PatientResponse;
import com.MyChart.services.SmsService;
import com.MyChart.services.SmsService.SmsResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/patients/{patientId}")
public class SmsController {
    private final SmsService service;

    public SmsController(SmsService service) {
        this.service = service;
    }

    public record SmsPreference(@NotNull Boolean optIn) {
    }

    @PutMapping("/sms-preference")
    public PatientResponse preference(@PathVariable UUID patientId, @Valid @RequestBody SmsPreference request) {
        return service.setPreference(patientId, request.optIn());
    }

    public record LanguageRequest(@NotNull String language) {
    }

    @PutMapping("/language")
    public PatientResponse language(@PathVariable UUID patientId, @Valid @RequestBody LanguageRequest request) {
        return service.setLanguage(patientId, request.language());
    }

    @GetMapping("/texts")
    public List<SmsResponse> texts(@PathVariable UUID patientId) {
        return service.history(patientId);
    }
}
