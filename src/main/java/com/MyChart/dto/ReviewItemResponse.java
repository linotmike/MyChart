package com.MyChart.dto;

import com.MyChart.models.DoctorReviewItem;
import com.MyChart.models.ReviewPriority;
import java.time.Instant;
import java.util.UUID;

public record ReviewItemResponse(UUID id, UUID patientId, String patientName, UUID providerId,
        UUID appointmentId, ReviewPriority priority, String summary, String details,
        Instant createdAt, String createdBy, Instant reviewedAt, String reviewedBy) {
    public static ReviewItemResponse from(DoctorReviewItem item) {
        return new ReviewItemResponse(item.getId(), item.getPatient().getId(),
                item.getPatient().getGivenName() + " " + item.getPatient().getFamilyName(),
                item.getProvider().getId(), item.getAppointment() == null ? null : item.getAppointment().getId(),
                item.getPriority(), item.getSummary(), item.getDetails(), item.getCreatedAt(),
                item.getCreatedBy().getEmail(), item.getReviewedAt(),
                item.getReviewedBy() == null ? null : item.getReviewedBy().getEmail());
    }
}
