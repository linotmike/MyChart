package com.MyChart.dto;

import com.MyChart.models.EncounterStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;

public record CreateEncounterRequest(
        @NotNull OffsetDateTime encounterAt,
        @NotBlank @Size(max = 80) String visitType,
        @NotNull EncounterStatus status
) {
}
