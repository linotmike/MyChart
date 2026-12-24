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
        AppointmentStatus status,
        String source,
        boolean cancellationAllowed
) {
    public static AppointmentResponse from(Appointment appointment) {
        return new AppointmentResponse(
                appointment.getId(),
                appointment.getPatient().getId(),
                appointment.getProvider().getId(),
                appointment.getProvider().getDisplayName(),
                appointment.getStartsAt(),
                appointment.getEndsAt(),
                appointment.getStatus(),
                ClinicalRecordDtos.sourceName(appointment.getSourceFacility()),
                appointment.getSourceFacility() == null || appointment.getSourceFacility().isOperational()
                        && appointment.getSourceFacility().getCapabilities().scheduling() == com.MyChart.models.WorkflowAuthority.EXTERNAL
        );
    }
}
