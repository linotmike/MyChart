package com.MyChart.settings;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/settings")
public class HospitalSettingsController {
    private final HospitalSettingsService service;

    public HospitalSettingsController(HospitalSettingsService service) {
        this.service = service;
    }

    @GetMapping
    public HospitalSettingsService.Settings get(@PathVariable UUID organizationId) {
        return service.get(organizationId);
    }

    @PutMapping
    public HospitalSettingsService.Settings update(@PathVariable UUID organizationId,
                                                   @Valid @RequestBody HospitalSettingsService.UpdateRequest request) {
        return service.update(organizationId, request);
    }

    @PostMapping("/prices")
    @ResponseStatus(HttpStatus.CREATED)
    public HospitalSettingsService.Price addPrice(@PathVariable UUID organizationId,
                                                  @Valid @RequestBody HospitalSettingsService.PriceRequest request) {
        return service.addPrice(organizationId, request);
    }

    @PutMapping("/prices/{priceId}")
    public HospitalSettingsService.Price changePrice(@PathVariable UUID organizationId, @PathVariable UUID priceId,
                                                     @Valid @RequestBody HospitalSettingsService.PriceRequest request) {
        return service.changePrice(organizationId, priceId, request);
    }

    @DeleteMapping("/prices/{priceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePrice(@PathVariable UUID organizationId, @PathVariable UUID priceId) {
        service.removePrice(organizationId, priceId);
    }
}
