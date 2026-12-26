package com.MyChart.services;

import com.MyChart.dto.FacilityDetailResponse;
import com.MyChart.dto.FacilityRequest;
import com.MyChart.dto.FacilityResponse;
import com.MyChart.dto.PageResponse;
import com.MyChart.dto.ProviderResponse;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Facility;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.FacilityType;
import com.MyChart.models.ProviderFacilityAffiliation;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.ProviderFacilityAffiliationRepository;
import com.MyChart.repositories.ProviderRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

/**
 * Facilities are managed by platform administrators. Every signed-in user can search and view
 * active facilities; suspended ones are visible to administrators only.
 */
@Service
public class FacilityService {
    private static final Sort BY_NAME = Sort.by("name").ascending();
    private final FacilityRepository facilities;
    private final ProviderRepository providers;
    private final ProviderFacilityAffiliationRepository affiliations;
    private final com.MyChart.organizations.OrganizationRepository organizations;

    public FacilityService(FacilityRepository facilities, ProviderRepository providers,
                           ProviderFacilityAffiliationRepository affiliations,
                           com.MyChart.organizations.OrganizationRepository organizations) {
        this.facilities = facilities;
        this.providers = providers;
        this.affiliations = affiliations;
        this.organizations = organizations;
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.FACILITY_CREATE, resource = "#result?.id()")
    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public FacilityResponse create(FacilityRequest request) {
        String license = optional(request.licenseNumber());
        if (license != null && facilities.existsByLicenseNumberIgnoreCase(license)) {
            throw new ConflictException("A facility with this license number already exists");
        }
        String registerId = optional(request.registerId());
        if (registerId != null && facilities.existsByRegisterIdIgnoreCase(registerId)) {
            throw new ConflictException("Another facility already has this Master Facility Register ID");
        }
        Facility facility = new Facility(request.name().trim(), request.type(), request.ownership(),
                request.region().trim(), request.city().trim());
        apply(facility, request, license);
        facility.setRegisterId(registerId);
        facility.setOrganization(request.organizationId() == null
                ? organizations.save(new com.MyChart.organizations.Organization(facility.getName(),
                        com.MyChart.organizations.OrganizationKind.valueOf(request.type().name())))
                : organizations.findById(request.organizationId())
                        .orElseThrow(() -> new BadRequestException("Organization not found")));
        return FacilityResponse.from(facilities.save(facility));
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.FACILITY_UPDATE, resource = "#id")
    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public FacilityResponse update(UUID id, FacilityRequest request) {
        Facility facility = find(id);
        String license = optional(request.licenseNumber());
        if (license != null && facilities.existsByLicenseNumberIgnoreCaseAndIdNot(license, id)) {
            throw new ConflictException("A facility with this license number already exists");
        }
        facility.setName(request.name().trim());
        facility.setType(request.type());
        facility.setOwnership(request.ownership());
        facility.setRegion(request.region().trim());
        facility.setCity(request.city().trim());
        apply(facility, request, license);
        if (request.registerId() != null) {
            String registerId = optional(request.registerId());
            if (registerId != null && facilities.existsByRegisterIdIgnoreCaseAndIdNot(registerId, id)) {
                throw new ConflictException("Another facility already has this Master Facility Register ID");
            }
            facility.setRegisterId(registerId);
        }
        return FacilityResponse.from(facility);
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.FACILITY_STATUS_UPDATE, resource = "#id")
    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public FacilityResponse setStatus(UUID id, FacilityStatus status) {
        Facility facility = find(id);
        facility.setStatus(status);
        return FacilityResponse.from(facility);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public PageResponse<FacilityResponse> adminList(FacilityStatus status, int page, int size) {
        Specification<Facility> spec = (root, query, cb) ->
                status == null ? cb.conjunction() : cb.equal(root.get("status"), status);
        return PageResponse.from(facilities.findAll(spec, PageRequest.of(page, size, BY_NAME)),
                FacilityResponse::from);
    }

    /** Search active facilities by part of the name, type and city. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public PageResponse<FacilityResponse> search(String text, FacilityType type, String city, int page, int size) {
        Specification<Facility> spec = (root, query, cb) -> cb.equal(root.get("status"), FacilityStatus.ACTIVE);
        String name = optional(text);
        if (name != null) {
            String pattern = "%" + escapeLike(name.toLowerCase(Locale.ROOT)) + "%";
            spec = spec.and((root, query, cb) -> cb.like(cb.lower(root.<String>get("name")), pattern, '\\'));
        }
        if (type != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("type"), type));
        }
        String cityName = optional(city);
        if (cityName != null) {
            String lower = cityName.toLowerCase(Locale.ROOT);
            spec = spec.and((root, query, cb) -> cb.equal(cb.lower(root.<String>get("city")), lower));
        }
        return PageResponse.from(facilities.findAll(spec, PageRequest.of(page, size, BY_NAME)),
                FacilityResponse::from);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public FacilityDetailResponse get(UUID id) {
        Facility facility = facilities.findById(id)
                .filter(found -> found.getStatus() == FacilityStatus.ACTIVE || isPlatformAdmin())
                .orElseThrow(() -> new ResourceNotFoundException("Facility not found"));
        return new FacilityDetailResponse(FacilityResponse.from(facility),
                affiliations.providersAt(id).stream().map(ProviderResponse::from).toList());
    }

    /** Idempotent: affiliating twice is not an error. Only active facilities accept new providers. */
    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public void affiliate(UUID facilityId, UUID providerId) {
        Facility facility = find(facilityId);
        if (facility.getStatus() != FacilityStatus.ACTIVE) {
            throw new BadRequestException("Suspended facilities cannot take new providers");
        }
        if (!providers.existsById(providerId)) {
            throw new ResourceNotFoundException("Provider not found");
        }
        var key = new ProviderFacilityAffiliation.Key(providerId, facilityId);
        if (!affiliations.existsById(key)) {
            affiliations.save(new ProviderFacilityAffiliation(providerId, facilityId));
        }
    }

    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public void unaffiliate(UUID facilityId, UUID providerId) {
        find(facilityId);
        affiliations.deleteById(new ProviderFacilityAffiliation.Key(providerId, facilityId));
    }

    private Facility find(UUID id) {
        return facilities.findById(id).orElseThrow(() -> new ResourceNotFoundException("Facility not found"));
    }

    private static void apply(Facility facility, FacilityRequest request, String license) {
        facility.setSubCity(optional(request.subCity()));
        facility.setAddressLine(optional(request.addressLine()));
        facility.setPhone(optional(request.phone()));
        facility.setLicenseNumber(license);
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static boolean isPlatformAdmin() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_PLATFORM_ADMIN".equals(authority.getAuthority()));
    }
}
