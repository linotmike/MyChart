package com.MyChart.models;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A lab report for one patient. Patients see it only after a provider releases it. */
@Entity
@Table(name = "lab_results")
public class LabResult extends ClinicalEntry {
    @Column(nullable = false, length = 120)
    private String name;
    @Column(name = "collected_at", nullable = false)
    private Instant collectedAt;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LabResultStatus status = LabResultStatus.PRELIMINARY;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ordered_by_provider_id", nullable = false, updatable = false)
    private Provider orderedBy;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performing_facility_id")
    private Facility performingFacility;
    @Column(length = 1000)
    private String note;
    @Column(name = "released_at")
    private Instant releasedAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "released_by_provider_id")
    private Provider releasedBy;
    @Column(name = "patient_viewed_at")
    private Instant patientViewedAt;
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "lab_result_components", joinColumns = @JoinColumn(name = "result_id"))
    @OrderColumn(name = "position")
    private List<LabComponent> components = new ArrayList<>();

    public boolean isReleased() { return releasedAt != null; }

    public void release(Provider provider, Instant at) {
        this.releasedBy = provider;
        this.releasedAt = at;
    }

    public void markViewed(Instant at) {
        if (patientViewedAt == null) patientViewedAt = at;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Instant getCollectedAt() { return collectedAt; }
    public void setCollectedAt(Instant collectedAt) { this.collectedAt = collectedAt; }
    public LabResultStatus getStatus() { return status; }
    public void setStatus(LabResultStatus status) { this.status = status; }
    public Provider getOrderedBy() { return orderedBy; }
    public void setOrderedBy(Provider orderedBy) { this.orderedBy = orderedBy; }
    public Facility getPerformingFacility() { return performingFacility; }
    public void setPerformingFacility(Facility performingFacility) { this.performingFacility = performingFacility; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public Instant getReleasedAt() { return releasedAt; }
    public Provider getReleasedBy() { return releasedBy; }
    public Instant getPatientViewedAt() { return patientViewedAt; }
    public List<LabComponent> getComponents() { return components; }
}
