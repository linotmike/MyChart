package com.MyChart.datarights;

import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A patient's request about their own data. */
@Entity
@Table(name = "record_requests")
public class RecordRequest {
    public enum Kind { CORRECTION, CLOSE_ACCOUNT }
    public enum Status { OPEN, DONE, DECLINED, WITHDRAWN }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private Kind kind;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.OPEN;
    @Column(length = 40, updatable = false)
    private String area;
    @Column(nullable = false, length = 2000, updatable = false)
    private String details;
    @Column(name = "requested_by", nullable = false, updatable = false)
    private UUID requestedBy;
    /** The doctor who answers a correction: the patient's primary doctor. Null for closing an account. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "provider_id", updatable = false)
    private Provider provider;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decided_by")
    private UUID decidedBy;
    @Column(length = 1000)
    private String response;

    protected RecordRequest() {}

    public RecordRequest(Patient patient, Kind kind, String area, String details, UUID requestedBy, Provider provider) {
        this.patient = patient;
        this.kind = kind;
        this.area = area;
        this.details = details;
        this.requestedBy = requestedBy;
        this.provider = provider;
        this.createdAt = Instant.now();
    }

    public void decide(Status outcome, String response, UUID by) {
        this.status = outcome;
        this.response = response;
        this.decidedBy = by;
        this.decidedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Patient getPatient() { return patient; }
    public Kind getKind() { return kind; }
    public Status getStatus() { return status; }
    public String getArea() { return area; }
    public String getDetails() { return details; }
    public UUID getRequestedBy() { return requestedBy; }
    public Provider getProvider() { return provider; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getResponse() { return response; }
}
