package com.MyChart.models;

import jakarta.persistence.*;

import java.time.LocalDate;

@Entity
@Table(name = "conditions")
public class Condition extends ClinicalEntry {
    @Column(nullable = false, length = 200)
    private String name;
    @Column(name = "icd10_code", length = 10)
    private String icd10Code;
    @Column(name = "onset_date")
    private LocalDate onsetDate;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ConditionStatus status = ConditionStatus.ACTIVE;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recorded_by_provider_id")
    private Provider recordedBy;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getIcd10Code() { return icd10Code; }
    public void setIcd10Code(String icd10Code) { this.icd10Code = icd10Code; }
    public LocalDate getOnsetDate() { return onsetDate; }
    public void setOnsetDate(LocalDate onsetDate) { this.onsetDate = onsetDate; }
    public ConditionStatus getStatus() { return status; }
    public void setStatus(ConditionStatus status) { this.status = status; }
    public Provider getRecordedBy() { return recordedBy; }
    public void setRecordedBy(Provider recordedBy) { this.recordedBy = recordedBy; }
}
