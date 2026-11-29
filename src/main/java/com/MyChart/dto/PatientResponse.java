package com.MyChart.dto;

import com.MyChart.models.Patient;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record PatientResponse(
        UUID id,
        String givenName,
        String familyName,
        LocalDate dateOfBirth,
        OffsetDateTime createdAt,
        UUID ownerProviderId,
        boolean accountLinked
) {
    public static PatientResponse from(Patient patient) {
        return new PatientResponse(
                patient.getId(),
                patient.getGivenName(),
                patient.getFamilyName(),
                patient.getDateOfBirth(),
                patient.getCreatedAt(),
                patient.getOwner() == null ? null : patient.getOwner().getId(),
                patient.getAccount() != null
        );
    }
}
