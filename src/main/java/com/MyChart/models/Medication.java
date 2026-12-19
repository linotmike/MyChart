package com.MyChart.models;

import jakarta.persistence.*;

import java.time.LocalDate;

@Entity
@Table(name = "medications")
public class Medication extends ClinicalEntry {
    @Column(nullable = false, length = 120)
    private String name;
    @Column(nullable = false, length = 80)
    private String dose;
    @Column(nullable = false, length = 300)
    private String instructions;
    @Column(name = "started_on", nullable = false)
    private LocalDate startedOn;
    @Column(name = "refills_left", nullable = false)
    private int refillsLeft;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MedicationStatus status = MedicationStatus.ACTIVE;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "prescribed_by_provider_id", nullable = false)
    private Provider prescribedBy;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDose() { return dose; }
    public void setDose(String dose) { this.dose = dose; }
    public String getInstructions() { return instructions; }
    public void setInstructions(String instructions) { this.instructions = instructions; }
    public LocalDate getStartedOn() { return startedOn; }
    public void setStartedOn(LocalDate startedOn) { this.startedOn = startedOn; }
    public int getRefillsLeft() { return refillsLeft; }
    public void setRefillsLeft(int refillsLeft) { this.refillsLeft = refillsLeft; }
    public MedicationStatus getStatus() { return status; }
    public void setStatus(MedicationStatus status) { this.status = status; }
    public Provider getPrescribedBy() { return prescribedBy; }
    public void setPrescribedBy(Provider prescribedBy) { this.prescribedBy = prescribedBy; }
}
