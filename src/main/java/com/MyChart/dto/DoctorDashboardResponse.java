package com.MyChart.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record DoctorDashboardResponse(LocalDate date, String timeZone, LocalDate upcomingThrough,
        Instant changesSince, List<DashboardAppointmentResponse> today,
        List<DashboardAppointmentResponse> upcoming, List<DashboardAppointmentResponse> recentChanges) {}
