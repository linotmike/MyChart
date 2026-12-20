package com.MyChart.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** A conversation between one patient and one provider. */
@Entity
@Table(name = "message_threads")
public class MessageThread {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "provider_id", nullable = false, updatable = false)
    private Provider provider;
    @Column(nullable = false, length = 120, updatable = false)
    private String subject;
    @Column(name = "started_by_account_id", nullable = false, updatable = false)
    private UUID startedByAccountId;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;
    @Column(name = "patient_read_at")
    private Instant patientReadAt;
    @Column(name = "provider_read_at")
    private Instant providerReadAt;

    protected MessageThread() {}

    public MessageThread(Patient patient, Provider provider, String subject, UUID startedByAccountId, Instant at) {
        this.patient = patient;
        this.provider = provider;
        this.subject = subject;
        this.startedByAccountId = startedByAccountId;
        this.createdAt = at;
        this.lastMessageAt = at;
    }

    /** Moves the thread to the top and marks it read for whoever just wrote in it. */
    public void received(boolean fromPatient, Instant at) {
        lastMessageAt = at;
        markRead(fromPatient, at);
    }

    public void markRead(boolean byPatient, Instant at) {
        if (byPatient) patientReadAt = at; else providerReadAt = at;
    }

    public boolean unreadFor(boolean patientSide) {
        Instant read = patientSide ? patientReadAt : providerReadAt;
        return read == null || read.isBefore(lastMessageAt);
    }

    public UUID getId() { return id; }
    public Patient getPatient() { return patient; }
    public Provider getProvider() { return provider; }
    public String getSubject() { return subject; }
    public UUID getStartedByAccountId() { return startedByAccountId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastMessageAt() { return lastMessageAt; }
}
