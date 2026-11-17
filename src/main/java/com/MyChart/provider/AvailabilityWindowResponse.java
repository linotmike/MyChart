package com.MyChart.provider;

import java.time.DayOfWeek;
import java.time.LocalTime;

public record AvailabilityWindowResponse(DayOfWeek dayOfWeek, LocalTime startTime, LocalTime endTime) {

    public static AvailabilityWindowResponse from(ProviderAvailability availability) {
        return new AvailabilityWindowResponse(
                availability.getDayOfWeek(),
                availability.getStartTime(),
                availability.getEndTime()
        );
    }
}
