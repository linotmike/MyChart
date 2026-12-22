package com.MyChart.connect;

import com.MyChart.models.Patient;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A one-time code a clinic prints for a patient, so they can join MyChart. Only a SHA-256 hash is kept. */
@Entity
@Table(name = "activation_codes")
public class ActivationCode {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @Column(name = "code_hash", nullable = false, length = 64, unique = true, updatable = false)
    private String codeHash;
    @Column(name = "issued_by", nullable = false, length = 200, updatable = false)
    private String issuedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;
    @Column(name = "used_at")
    private Instant usedAt;

    protected ActivationCode() {}

    public ActivationCode(Patient patient, String codeHash, String issuedBy, Instant createdAt, Instant expiresAt) {
        this.patient = patient;
        this.codeHash = codeHash;
        this.issuedBy = issuedBy;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public Patient getPatient() { return patient; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getUsedAt() { return usedAt; }
    public void setUsedAt(Instant usedAt) { this.usedAt = usedAt; }
    public boolean usableAt(Instant now) { return usedAt == null && expiresAt.isAfter(now); }
}
