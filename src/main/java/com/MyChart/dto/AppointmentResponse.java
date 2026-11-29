package com.MyChart.dto;

import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentStatus;
import java.time.Instant;
import java.util.UUID;

public record AppointmentResponse(
        UUID id,
        UUID patientId,
        UUID providerId,
        String providerName,
        Instant startsAt,
        Instant endsAt,
        AppointmentStatus status
) {
    public static AppointmentResponse from(Appointment appointment) {
        return new AppointmentResponse(
                appointment.getId(),
                appointment.getPatient().getId(),
                appointment.getProvider().getId(),
                appointment.getProvider().getDisplayName(),
                appointment.getStartsAt(),
                appointment.getEndsAt(),
                appointment.getStatus()
        );
    }
}
