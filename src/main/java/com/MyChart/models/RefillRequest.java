package com.MyChart.models;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refill_requests")
public class RefillRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "medication_id", nullable = false, updatable = false)
    private Medication medication;
    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;
    @Column(name = "requested_by_account_id", nullable = false, updatable = false)
    private UUID requestedByAccountId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RefillStatus status = RefillStatus.PENDING;
    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decided_by_provider_id")
    private Provider decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_note", length = 500)
    private String decisionNote;

    protected RefillRequest() {}

    /** Records the provider's answer. Only a pending request can be answered, and only once. */
    public void decide(RefillStatus decision, Provider provider, String note, Instant at) {
        if (status != RefillStatus.PENDING || decision == RefillStatus.PENDING) throw new IllegalStateException("Already answered");
        this.status = decision;
        this.decidedBy = provider;
        this.decisionNote = note;
        this.decidedAt = at;
    }

    public RefillRequest(Medication medication, UUID requestedByAccountId) {
        this.medication = medication;
        this.patientId = medication.getPatient().getId();
        this.requestedByAccountId = requestedByAccountId;
        this.requestedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Medication getMedication() { return medication; }
    public UUID getPatientId() { return patientId; }
    public UUID getRequestedByAccountId() { return requestedByAccountId; }
    public RefillStatus getStatus() { return status; }
    public Instant getRequestedAt() { return requestedAt; }
    public Provider getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getDecisionNote() { return decisionNote; }
}
