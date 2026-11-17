package com.MyChart.provider;

import com.MyChart.appointment.AppointmentResponse;
import com.MyChart.appointment.AppointmentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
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
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/providers")
@Profile("local")
@Validated
public class ProviderController {

    private final ProviderService providerService;
    private final AppointmentService appointmentService;

    public ProviderController(ProviderService providerService, AppointmentService appointmentService) {
        this.providerService = providerService;
        this.appointmentService = appointmentService;
    }

    @GetMapping
    public List<ProviderResponse> listProviders() {
        return providerService.listProviders();
    }

    @PostMapping
    public ResponseEntity<ProviderResponse> createProvider(@Valid @RequestBody CreateProviderRequest request) {
        ProviderResponse response = providerService.createProvider(request);
        return ResponseEntity.created(URI.create("/api/v1/providers/" + response.id())).body(response);
    }

    @GetMapping("/{providerId}/availability")
    public List<AvailabilityWindowResponse> listAvailability(@PathVariable UUID providerId) {
        return providerService.listAvailability(providerId);
    }

    @PutMapping("/{providerId}/availability")
    public List<AvailabilityWindowResponse> replaceAvailability(
            @PathVariable UUID providerId,
            @Valid @RequestBody ReplaceAvailabilityRequest request
    ) {
        return providerService.replaceAvailability(providerId, request);
    }

    @PostMapping("/{providerId}/time-off")
    public ResponseEntity<Void> addTimeOff(
            @PathVariable UUID providerId,
            @Valid @RequestBody CreateTimeOffRequest request
    ) {
        providerService.addTimeOff(providerId, request);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{providerId}/available-slots")
    public List<AvailableSlotResponse> getAvailableSlots(
            @PathVariable UUID providerId,
            @RequestParam @NotNull LocalDate date
    ) {
        return providerService.getAvailableSlots(providerId, date);
    }

    @GetMapping("/{providerId}/appointments")
    public List<AppointmentResponse> listAppointments(@PathVariable UUID providerId) {
        return appointmentService.listForProvider(providerId);
    }
}
