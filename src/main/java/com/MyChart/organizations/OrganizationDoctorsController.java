package com.MyChart.organizations;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/doctors")
public class OrganizationDoctorsController {
    private final OrganizationDoctorsService service;

    public OrganizationDoctorsController(OrganizationDoctorsService service) {
        this.service = service;
    }

    @GetMapping
    public List<OrganizationDoctorsService.DoctorAt> list(@PathVariable UUID organizationId) {
        return service.doctors(organizationId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrganizationDoctorsService.DoctorAt add(@PathVariable UUID organizationId,
                                                   @Valid @RequestBody OrganizationDoctorsService.AddDoctorRequest request) {
        return service.add(organizationId, request);
    }

    @DeleteMapping("/{providerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID organizationId, @PathVariable UUID providerId, @RequestParam UUID facilityId) {
        service.remove(organizationId, facilityId, providerId);
    }
}
