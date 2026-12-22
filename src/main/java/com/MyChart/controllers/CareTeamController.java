package com.MyChart.controllers;

import com.MyChart.dto.AccessContextResponse;
import com.MyChart.dto.ProviderResponse;
import com.MyChart.dto.StaffResponse;
import com.MyChart.services.CareTeamService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/access")
@Profile({"local", "staging", "prod"})
public class CareTeamController {
    private final CareTeamService service;

    public CareTeamController(CareTeamService service) {
        this.service = service;
    }

    @GetMapping("/context")
    public AccessContextResponse context() {
        return service.context();
    }

    @GetMapping("/patients/{patientId}/providers")
    public List<ProviderResponse> providers(@PathVariable UUID patientId) {
        return service.providersForPatient(patientId);
    }

    @PutMapping("/patients/{patientId}/providers/{providerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void share(@PathVariable UUID patientId, @PathVariable UUID providerId) {
        service.addProvider(patientId, providerId);
    }

    @GetMapping("/patients/{patientId}/booking-providers")
    public List<ProviderResponse> bookingProviders(@PathVariable UUID patientId) {
        return service.bookingProvidersForPatient(patientId);
    }

    @DeleteMapping("/patients/{patientId}/providers/{providerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unshare(@PathVariable UUID patientId, @PathVariable UUID providerId) {
        service.removeProvider(patientId, providerId);
    }

    @GetMapping("/staff")
    public List<StaffResponse> staff(@RequestParam(required = false) UUID patientId) {
        return service.staff(patientId);
    }

    @PutMapping("/patients/{patientId}/staff/{staffId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void assign(@PathVariable UUID patientId, @PathVariable UUID staffId) {
        service.assignStaff(patientId, staffId);
    }

    @DeleteMapping("/patients/{patientId}/staff/{staffId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unassign(@PathVariable UUID patientId, @PathVariable UUID staffId) {
        service.unassignStaff(patientId, staffId);
    }

    @DeleteMapping("/staff/{staffId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID staffId) {
        service.revokeStaff(staffId);
    }
}
