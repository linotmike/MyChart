package com.MyChart.dto;

import com.MyChart.models.ProviderApplication;
import com.MyChart.models.ProviderApplicationStatus;

import java.time.Instant;
import java.util.UUID;

public record ProviderApplicationResponse(
        UUID id,
        String email,
        String displayName,
        ProviderApplicationStatus status,
        Instant submittedAt,
        String reviewedBy,
        Instant reviewedAt,
        String denialReason
) {
    public static ProviderApplicationResponse from(ProviderApplication application) {
        return new ProviderApplicationResponse(
                application.getId(), application.getAccount().getEmail(), application.getDisplayName(),
                application.getStatus(), application.getSubmittedAt(), application.getReviewerEmail(),
                application.getReviewedAt(), application.getDenialReason());
    }
}
