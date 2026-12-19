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

    protected RefillRequest() {}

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
    public void setStatus(RefillStatus status) { this.status = status; }
    public Instant getRequestedAt() { return requestedAt; }
}
