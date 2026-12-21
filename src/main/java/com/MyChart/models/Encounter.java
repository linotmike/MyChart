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

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "encounters")
public class Encounter {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** Set when the entry was sent by a connected facility's EMR; such entries are read-only here. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_facility_id", updatable = false)
    private Facility sourceFacility;
    @Column(name = "external_id", length = 160, updatable = false)
    private String externalId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false)
    private Patient patient;

    @Column(name = "encounter_at", nullable = false)
    private OffsetDateTime encounterAt;

    @Column(name = "visit_type", nullable = false, length = 80)
    private String visitType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EncounterStatus status;

    public Encounter() {
    }

    public UUID getId() {
        return id;
    }

    public Patient getPatient() {
        return patient;
    }

    public void setPatient(Patient patient) {
        this.patient = patient;
    }

    public OffsetDateTime getEncounterAt() {
        return encounterAt;
    }

    public void setEncounterAt(OffsetDateTime encounterAt) {
        this.encounterAt = encounterAt;
    }

    public String getVisitType() {
        return visitType;
    }

    public void setVisitType(String visitType) {
        this.visitType = visitType;
    }

    public EncounterStatus getStatus() {
        return status;
    }

    public void setStatus(EncounterStatus status) {
        this.status = status;
    }

    public Facility getSourceFacility() { return sourceFacility; }
    public String getExternalId() { return externalId; }
    public void setSource(Facility facility, String externalId) { this.sourceFacility = facility; this.externalId = externalId; }
    public boolean isImported() { return sourceFacility != null; }
}
