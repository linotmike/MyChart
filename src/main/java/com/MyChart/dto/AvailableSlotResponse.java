package com.MyChart.dto;

import java.time.Instant;

public record AvailableSlotResponse(Instant startsAt, Instant endsAt) {
}
