package com.MyChart.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * {@code nationalId} and {@code phoneNumber} are optional. Set {@code acknowledgePossibleDuplicate}
 * after a {@code possible-duplicate} response once the patient is confirmed to be a different person.
 */
public record CreatePatientRequest(
        @NotBlank @Size(max = 100) String givenName,
        @NotBlank @Size(max = 100) String familyName,
        @NotNull @Past LocalDate dateOfBirth,
        @Size(max = 32) String nationalId,
        @Size(max = 24) String phoneNumber,
        Boolean acknowledgePossibleDuplicate
) {
    public CreatePatientRequest(String givenName, String familyName, LocalDate dateOfBirth) {
        this(givenName, familyName, dateOfBirth, null, null, null);
    }
}
