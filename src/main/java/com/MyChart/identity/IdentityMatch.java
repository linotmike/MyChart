package com.MyChart.identity;

import com.MyChart.models.Facility;
import com.MyChart.models.Patient;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Two patient records that might be the same person. Never acted on without a person's decision. */
@Entity
@Table(name = "patient_identity_matches")
public class IdentityMatch {
    public enum Status { PENDING, LINKED, DISMISSED, UNLINKED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    /** The newer record, usually created by a connected facility's EMR. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    /** The existing record it may belong to. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "candidate_id", nullable = false, updatable = false)
    private Patient candidate;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "facility_id", updatable = false)
    private Facility facility;
    @Column(nullable = false, length = 200, updatable = false)
    private String reason;
    @Column(name = "claimed_national_id", length = 32, updatable = false)
    private String claimedNationalId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PENDING;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decided_by_account_id")
    private UUID decidedByAccountId;
    @Column(name = "decision_note", length = 300)
    private String decisionNote;

    protected IdentityMatch() {}

    public IdentityMatch(Patient patient, Patient candidate, Facility facility, String reason, String claimedNationalId) {
        this.patient = patient;
        this.candidate = candidate;
        this.facility = facility;
        this.reason = reason;
        this.claimedNationalId = claimedNationalId;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Patient getPatient() { return patient; }
    public Patient getCandidate() { return candidate; }
    public Facility getFacility() { return facility; }
    public String getReason() { return reason; }
    public String getClaimedNationalId() { return claimedNationalId; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getDecisionNote() { return decisionNote; }

    public void decide(Status status, UUID accountId, String note) {
        this.status = status;
        this.decidedAt = Instant.now();
        this.decidedByAccountId = accountId;
        this.decisionNote = note;
    }
}
