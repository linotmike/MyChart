package com.MyChart.models;

import jakarta.persistence.*;

@Entity
@Table(name = "allergies")
public class Allergy extends ClinicalEntry {
    @Column(nullable = false, length = 120)
    private String substance;
    @Column(length = 200)
    private String reaction;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AllergySeverity severity;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AllergyStatus status = AllergyStatus.ACTIVE;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recorded_by_provider_id")
    private Provider recordedBy;

    public String getSubstance() { return substance; }
    public void setSubstance(String substance) { this.substance = substance; }
    public String getReaction() { return reaction; }
    public void setReaction(String reaction) { this.reaction = reaction; }
    public AllergySeverity getSeverity() { return severity; }
    public void setSeverity(AllergySeverity severity) { this.severity = severity; }
    public AllergyStatus getStatus() { return status; }
    public void setStatus(AllergyStatus status) { this.status = status; }
    public Provider getRecordedBy() { return recordedBy; }
    public void setRecordedBy(Provider recordedBy) { this.recordedBy = recordedBy; }
}
