package com.MyChart.dto;

import com.MyChart.models.Facility;
import com.MyChart.models.FacilityOwnership;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.FacilityType;

import java.util.UUID;

public record FacilityResponse(
        UUID id,
        String name,
        FacilityType type,
        FacilityOwnership ownership,
        String region,
        String city,
        String subCity,
        String addressLine,
        String phone,
        String licenseNumber,
        FacilityStatus status,
        com.MyChart.models.RecordSystem recordSystem,
        String externalSystemName,
        UUID organizationId,
        com.MyChart.models.FacilityCapabilities capabilities,
        String registerId
) {
    public static FacilityResponse from(Facility facility) {
        return new FacilityResponse(facility.getId(), facility.getName(), facility.getType(),
                facility.getOwnership(), facility.getRegion(), facility.getCity(), facility.getSubCity(),
                facility.getAddressLine(), facility.getPhone(), facility.getLicenseNumber(), facility.getStatus(),
                facility.getRecordSystem(), facility.getExternalSystemName(), facility.getOrganizationId(), facility.getCapabilities(),
                facility.getRegisterId());
    }
}
