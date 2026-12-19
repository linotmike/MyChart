package com.MyChart.models;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.UUID;

/**
 * One entry in the append-only access log. There are no setters: rows are written once and never
 * changed. On PostgreSQL a trigger also rejects UPDATE, DELETE and TRUNCATE.
 */
@Entity
@Immutable
@Table(name = "access_events")
public class AccessEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40, updatable = false)
    private AccessAction action;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private AccessOutcome outcome;
    @Column(name = "actor_account_id", updatable = false)
    private UUID actorAccountId;
    @Column(name = "actor_email", length = 254, updatable = false)
    private String actorEmail;
    @Column(name = "actor_role", length = 30, updatable = false)
    private String actorRole;
    @Column(name = "patient_id", updatable = false)
    private UUID patientId;
    @Column(name = "resource_id", updatable = false)
    private UUID resourceId;
    @Column(name = "client_ip", length = 45, updatable = false)
    private String clientIp;

    protected AccessEvent() {}

    public AccessEvent(Instant occurredAt, AccessAction action, AccessOutcome outcome, UUID actorAccountId,
                       String actorEmail, String actorRole, UUID patientId, UUID resourceId, String clientIp) {
        this.occurredAt = occurredAt;
        this.action = action;
        this.outcome = outcome;
        this.actorAccountId = actorAccountId;
        this.actorEmail = actorEmail;
        this.actorRole = actorRole;
        this.patientId = patientId;
        this.resourceId = resourceId;
        this.clientIp = clientIp;
    }

    public UUID getId() { return id; }
    public Instant getOccurredAt() { return occurredAt; }
    public AccessAction getAction() { return action; }
    public AccessOutcome getOutcome() { return outcome; }
    public UUID getActorAccountId() { return actorAccountId; }
    public String getActorEmail() { return actorEmail; }
    public String getActorRole() { return actorRole; }
    public UUID getPatientId() { return patientId; }
    public UUID getResourceId() { return resourceId; }
    public String getClientIp() { return clientIp; }
}
