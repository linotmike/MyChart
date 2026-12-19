package com.MyChart.dto;

import jakarta.validation.constraints.Size;

/** Replaces both identifiers; send null or blank to clear one. */
public record UpdatePatientIdentifiersRequest(
        @Size(max = 32) String nationalId,
        @Size(max = 24) String phoneNumber
) {
}
