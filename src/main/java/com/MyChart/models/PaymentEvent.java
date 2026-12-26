package com.MyChart.models;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** One thing that happened to a payment. Append-only: the database refuses changes and deletions. */
@Entity
@Table(name = "payment_events")
public class PaymentEvent {
    public enum Kind { STARTED, REUSED, EXPIRED, CHECKED, SUCCEEDED, FAILED, MISMATCH, PAID_TWICE, REFUNDED, RECEIVED_AT_COUNTER }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private Kind event;
    @Column(length = 300, updatable = false)
    private String detail;
    @Column(name = "actor_account_id", updatable = false)
    private UUID actorAccountId;
    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected PaymentEvent() {}

    public PaymentEvent(UUID paymentId, Kind event, String detail, UUID actorAccountId, Instant occurredAt) {
        this.paymentId = paymentId;
        this.event = event;
        this.detail = detail == null || detail.length() <= 300 ? detail : detail.substring(0, 299) + "…";
        this.actorAccountId = actorAccountId;
        this.occurredAt = occurredAt;
    }

    public Kind getEvent() { return event; }
    public String getDetail() { return detail; }
    public Instant getOccurredAt() { return occurredAt; }
}
