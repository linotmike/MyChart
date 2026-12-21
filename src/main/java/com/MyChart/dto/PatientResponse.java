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
        String nationalId,
        String phoneNumber,
        OffsetDateTime createdAt,
        UUID ownerProviderId,
        boolean accountLinked,
        boolean smsOptIn,
        String preferredLanguage
) {
    public static PatientResponse from(Patient patient) {
        return new PatientResponse(
                patient.getId(),
                patient.getGivenName(),
                patient.getFamilyName(),
                patient.getDateOfBirth(),
                patient.getNationalId(),
                patient.getPhoneNumber(),
                patient.getCreatedAt(),
                patient.getOwner() == null ? null : patient.getOwner().getId(),
                patient.getAccount() != null,
                patient.isSmsOptIn(),
                patient.getPreferredLanguage()
        );
    }
}
