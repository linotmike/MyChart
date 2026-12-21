package com.MyChart.connect;

import com.MyChart.models.Facility;
import com.MyChart.models.Patient;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * How a connected facility's EMR names a patient: its own medical record number, or the id of its FHIR Patient
 * resource. Scoped to the facility, so two hospitals' record number 1001 are different people.
 */
@Entity
@Table(name = "patient_identifiers")
public class PatientIdentifier {
    /** The system under which a facility's FHIR Patient resource id is kept. */
    public static final String RESOURCE_ID = "urn:mychart:fhir-resource-id";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "facility_id", nullable = false, updatable = false)
    private Facility facility;
    @Column(name = "identifier_system", nullable = false, length = 200, updatable = false)
    private String system;
    @Column(name = "identifier_value", nullable = false, length = 120, updatable = false)
    private String value;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PatientIdentifier() {}

    public PatientIdentifier(Patient patient, Facility facility, String system, String value) {
        this.patient = patient;
        this.facility = facility;
        this.system = system;
        this.value = value;
        this.createdAt = Instant.now();
    }

    public Patient getPatient() { return patient; }
    public Facility getFacility() { return facility; }
    public String getSystem() { return system; }
    public String getValue() { return value; }
}
