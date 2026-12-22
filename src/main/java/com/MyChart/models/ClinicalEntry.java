package com.MyChart.models;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Shared columns of an entry on a patient's clinical record. */
@MappedSuperclass
public abstract class ClinicalEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Set when the entry was sent by a connected facility's EMR; such entries are read-only here. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_facility_id", updatable = false)
    private Facility sourceFacility;
    @Column(name = "external_id", length = 160, updatable = false)
    private String externalId;

    @PrePersist
    void onCreate() {
        recordedAt = Instant.now();
        updatedAt = recordedAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Patient getPatient() { return patient; }
    public void setPatient(Patient patient) { this.patient = patient; }
    public Instant getRecordedAt() { return recordedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Facility getSourceFacility() { return sourceFacility; }
    public String getExternalId() { return externalId; }
    public void setSource(Facility facility, String externalId) { this.sourceFacility = facility; this.externalId = externalId; }
    public boolean isImported() { return sourceFacility != null; }

}
