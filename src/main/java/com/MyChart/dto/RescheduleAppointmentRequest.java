package com.MyChart.dto;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;

public record RescheduleAppointmentRequest(@NotNull Instant startsAt) {}
