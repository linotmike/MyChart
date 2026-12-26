package com.MyChart.frontdesk;

import com.MyChart.models.Patient;
import com.MyChart.organizations.Organization;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** A patient registered at a hospital or clinic: on its front desk's list, with the hospital's own number for them. */
@Entity
@Table(name = "patient_registrations")
public class PatientRegistration {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false, updatable = false)
    private Organization organization;
    @Column(name = "hospital_number", length = 40)
    private String hospitalNumber;
    @Column(name = "registered_at", nullable = false, updatable = false)
    private Instant registeredAt;
    @Column(name = "registered_by_account_id", nullable = false, updatable = false)
    private UUID registeredBy;

    protected PatientRegistration() {}

    public PatientRegistration(Patient patient, Organization organization, String hospitalNumber, UUID registeredBy) {
        this.patient = patient;
        this.organization = organization;
        this.hospitalNumber = hospitalNumber;
        this.registeredBy = registeredBy;
        this.registeredAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Patient getPatient() { return patient; }
    public Organization getOrganization() { return organization; }
    public String getHospitalNumber() { return hospitalNumber; }
    public void setHospitalNumber(String hospitalNumber) { this.hospitalNumber = hospitalNumber; }
    public Instant getRegisteredAt() { return registeredAt; }
}
