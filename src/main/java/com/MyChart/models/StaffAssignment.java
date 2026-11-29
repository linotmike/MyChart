package com.MyChart.models;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "staff_assignments", uniqueConstraints =
        @UniqueConstraint(name = "uk_staff_assignment", columnNames = {"patient_id", "provider_id", "staff_id"}))
public class StaffAssignment {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "provider_id", nullable = false)
    private Provider provider;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "staff_id", nullable = false)
    private Account staff;

    protected StaffAssignment() {}

    public StaffAssignment(Patient patient, Provider provider, Account staff) {
        this.patient = patient;
        this.provider = provider;
        this.staff = staff;
    }
}
