package com.MyChart.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** A text message in the outbox. {@code dedupeKey} makes sure the same reminder is never queued twice. */
@Entity
@Table(name = "sms_messages")
public class SmsMessage {
    public static final int MAX_ATTEMPTS = 3;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @Column(name = "to_phone", nullable = false, length = 16, updatable = false)
    private String toPhone;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private SmsKind kind;
    @Column(nullable = false, length = 320, updatable = false)
    private String body;
    @Column(name = "dedupe_key", nullable = false, length = 80, updatable = false)
    private String dedupeKey;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SmsStatus status = SmsStatus.QUEUED;
    @Column(nullable = false)
    private int attempts;
    @Column(name = "provider_message_id", length = 100)
    private String providerMessageId;
    @Column(name = "last_error", length = 200)
    private String lastError;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "sent_at")
    private Instant sentAt;
    @Column(name = "appointment_id", updatable = false)
    private UUID appointmentId;
    @Column(name = "appointment_starts_at", updatable = false)
    private Instant appointmentStartsAt;

    protected SmsMessage() {}

    public SmsMessage(Patient patient, SmsKind kind, String body, String dedupeKey, Instant at) {
        this.patient = patient;
        this.toPhone = patient.getPhoneNumber();
        this.kind = kind;
        this.body = body;
        this.dedupeKey = dedupeKey;
        this.createdAt = at;
    }

    public SmsMessage(Appointment appointment, String body, String dedupeKey, Instant at) {
        this(appointment.getPatient(), SmsKind.APPOINTMENT_REMINDER, body, dedupeKey, at);
        this.appointmentId = appointment.getId();
        this.appointmentStartsAt = appointment.getStartsAt();
    }

    public void cancel(String reason) {
        this.status = SmsStatus.CANCELLED;
        this.lastError = reason;
    }

    public void sent(String providerMessageId, Instant at) {
        this.attempts++;
        this.status = SmsStatus.SENT;
        this.providerMessageId = providerMessageId;
        this.sentAt = at;
        this.lastError = null;
    }

    public void failedAttempt(String error) {
        this.attempts++;
        this.lastError = error == null ? null : error.substring(0, Math.min(error.length(), 200));
        if (attempts >= MAX_ATTEMPTS) this.status = SmsStatus.FAILED;
    }

    public UUID getId() { return id; }
    public Patient getPatient() { return patient; }
    public String getToPhone() { return toPhone; }
    public SmsKind getKind() { return kind; }
    public String getBody() { return body; }
    public String getDedupeKey() { return dedupeKey; }
    public SmsStatus getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public String getProviderMessageId() { return providerMessageId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getSentAt() { return sentAt; }
    public UUID getAppointmentId() { return appointmentId; }
    public Instant getAppointmentStartsAt() { return appointmentStartsAt; }
}
