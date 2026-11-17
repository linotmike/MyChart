package com.MyChart.provider;

import java.time.Instant;

public record AvailableSlotResponse(Instant startsAt, Instant endsAt) {
}
