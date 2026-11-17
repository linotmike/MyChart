package com.MyChart.appointment;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

public record BookAppointmentRequest(
        @NotNull UUID providerId,
        @NotNull Instant startsAt
) {
}
