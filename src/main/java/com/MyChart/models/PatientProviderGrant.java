package com.MyChart.models;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "patient_provider_grants", uniqueConstraints =
        @UniqueConstraint(name = "uk_patient_provider_grant", columnNames = {"patient_id", "provider_id"}))
public class PatientProviderGrant {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "provider_id", nullable = false)
    private Provider provider;

    protected PatientProviderGrant() {}

    public PatientProviderGrant(Patient patient, Provider provider) {
        this.patient = patient;
        this.provider = provider;
    }

    public Provider getProvider() {
        return provider;
    }
}
