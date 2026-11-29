package com.MyChart.dto;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;

public record CreateTimeOffRequest(
        @NotNull Instant startsAt,
        @NotNull Instant endsAt
) {
}
