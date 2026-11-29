package com.MyChart.dto;

import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentChange;
import java.time.Instant;

public record DashboardAppointmentResponse(AppointmentResponse appointment, String patientName,
        Instant lastChangedAt, AppointmentChange lastChange) {
    public static DashboardAppointmentResponse from(Appointment appointment) {
        return new DashboardAppointmentResponse(AppointmentResponse.from(appointment),
                appointment.getPatient().getGivenName() + " " + appointment.getPatient().getFamilyName(),
                appointment.getLastChangedAt(), appointment.getLastChange());
    }
}
