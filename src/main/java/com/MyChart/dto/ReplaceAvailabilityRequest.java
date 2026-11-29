package com.MyChart.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ReplaceAvailabilityRequest(
        @NotNull @Size(max = 42) List<@NotNull @Valid WeeklyAvailabilityWindowRequest> windows
) {
}
