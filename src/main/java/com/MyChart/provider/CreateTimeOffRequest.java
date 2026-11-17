package com.MyChart.provider;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;

public record CreateTimeOffRequest(
        @NotNull Instant startsAt,
        @NotNull Instant endsAt
) {
}
