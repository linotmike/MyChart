package com.MyChart.dto;

import com.MyChart.models.AccessAction;
import com.MyChart.models.AccessEvent;
import com.MyChart.models.AccessOutcome;

import java.time.Instant;
import java.util.UUID;

/** What a patient sees about one access to their record. The client IP is kept internal. */
public record AccessEventResponse(
        UUID id,
        Instant occurredAt,
        AccessAction action,
        AccessOutcome outcome,
        String actorEmail,
        String actorRole,
        UUID resourceId
) {
    public static AccessEventResponse from(AccessEvent event) {
        return new AccessEventResponse(event.getId(), event.getOccurredAt(), event.getAction(), event.getOutcome(),
                event.getActorEmail(), event.getActorRole(), event.getResourceId());
    }
}
