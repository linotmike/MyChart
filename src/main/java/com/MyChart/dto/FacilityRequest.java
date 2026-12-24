package com.MyChart.dto;

import com.MyChart.models.FacilityOwnership;
import com.MyChart.models.FacilityType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Create or replace a facility's details. Optional fields that are blank are stored as empty. */
public record FacilityRequest(
        @NotBlank @Size(max = 160) String name,
        @NotNull FacilityType type,
        @NotNull FacilityOwnership ownership,
        @NotBlank @Size(max = 60) String region,
        @NotBlank @Size(max = 80) String city,
        @Size(max = 80) String subCity,
        @Size(max = 200) String addressLine,
        @Pattern(regexp = "^$|^\\+?[0-9 ()-]{7,30}$") String phone,
        @Size(max = 60) String licenseNumber,
        /** Optional on create: the organization that runs it. Without one, a new organization of the same name is made. Ignored on update. */
        java.util.UUID organizationId,
        /** Master Facility Register ID. Left out on update, it stays as it is; blank clears it. */
        @Pattern(regexp = "^[A-Za-z0-9_-]{0,60}$", message = "Use the ID exactly as the Master Facility Register shows it") String registerId
) {
}
