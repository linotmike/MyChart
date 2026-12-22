package com.MyChart.organizations;

import com.MyChart.dto.FacilityResponse;
import com.MyChart.models.FacilityStatus;
import com.MyChart.organizations.OrganizationService.*;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
public class OrganizationController {
    private final OrganizationService service;

    public OrganizationController(OrganizationService service) {
        this.service = service;
    }

    // Platform administrators.

    @GetMapping("/api/v1/admin/organizations")
    public List<OrganizationSummary> list() {
        return service.list();
    }

    @PostMapping("/api/v1/admin/organizations")
    @ResponseStatus(HttpStatus.CREATED)
    public OrganizationSummary create(@Valid @RequestBody OrganizationRequest request) {
        return service.create(request);
    }

    @PutMapping("/api/v1/admin/organizations/{id}")
    public OrganizationSummary update(@PathVariable UUID id, @Valid @RequestBody OrganizationRequest request) {
        return service.update(id, request);
    }

    @PostMapping("/api/v1/admin/organizations/{id}/suspend")
    public OrganizationSummary suspend(@PathVariable UUID id) {
        return service.setStatus(id, FacilityStatus.SUSPENDED);
    }

    @PostMapping("/api/v1/admin/organizations/{id}/activate")
    public OrganizationSummary activate(@PathVariable UUID id) {
        return service.setStatus(id, FacilityStatus.ACTIVE);
    }

    @PutMapping("/api/v1/admin/facilities/{facilityId}/organization")
    public FacilityResponse move(@PathVariable UUID facilityId, @Valid @RequestBody MoveRequest request) {
        return service.moveFacility(facilityId, request.organizationId());
    }

    // Doctors and staff: their organizations; administrators: manage one.

    @GetMapping("/api/v1/organizations/mine")
    public List<Membership> mine() {
        return service.mine();
    }

    @GetMapping("/api/v1/organizations/{organizationId}")
    public OrganizationDetail detail(@PathVariable UUID organizationId) {
        return service.detail(organizationId);
    }

    @GetMapping("/api/v1/organizations/{organizationId}/members")
    public List<MemberView> members(@PathVariable UUID organizationId) {
        return service.members(organizationId);
    }

    @PostMapping("/api/v1/organizations/{organizationId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public MemberView add(@PathVariable UUID organizationId, @Valid @RequestBody MemberRequest request) {
        return service.addMember(organizationId, request);
    }

    @PutMapping("/api/v1/organizations/{organizationId}/members/{memberId}")
    public MemberView changeRole(@PathVariable UUID organizationId, @PathVariable UUID memberId,
                                 @Valid @RequestBody RoleRequest request) {
        return service.changeRole(organizationId, memberId, request.role());
    }

    @DeleteMapping("/api/v1/organizations/{organizationId}/members/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID organizationId, @PathVariable UUID memberId) {
        service.removeMember(organizationId, memberId);
    }

    @PutMapping("/api/v1/organizations/{organizationId}/facilities/{facilityId}/contact")
    public FacilityResponse contact(@PathVariable UUID organizationId, @PathVariable UUID facilityId,
                                    @Valid @RequestBody ContactRequest request) {
        return service.updateContact(organizationId, facilityId, request);
    }
}
