package com.MyChart.connect;

import com.MyChart.models.Appointment;
import com.MyChart.models.Facility;
import com.MyChart.models.Medication;
import com.MyChart.models.Patient;
import com.MyChart.models.RefillRequest;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Something a patient asked a connected facility for. Its EMR sees it as a FHIR Task and answers there. */
@Entity
@Table(name = "facility_requests")
public class FacilityRequest {
    public enum Kind { REFILL, APPOINTMENT, APPOINTMENT_CANCEL }

    /** FHIR Task statuses MyChart uses. */
    public enum Status {
        REQUESTED, ACCEPTED, IN_PROGRESS, COMPLETED, REJECTED, CANCELLED;

        public boolean open() { return this == REQUESTED || this == ACCEPTED || this == IN_PROGRESS; }

        public String fhir() { return name().toLowerCase().replace('_', '-'); }

        public static Status fromFhir(String code) {
            if (code == null) return null;
            for (Status status : values()) if (status.fhir().equals(code)) return status;
            return null;
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "facility_id", nullable = false, updatable = false)
    private Facility facility;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private Kind kind;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.REQUESTED;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "medication_id", updatable = false)
    private Medication medication;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "refill_request_id", updatable = false)
    private RefillRequest refillRequest;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "appointment_id", updatable = false)
    private Appointment appointment;
    @Column(length = 1000, updatable = false)
    private String details;
    @Column(name = "response_note", length = 1000)
    private String responseNote;
    @Column(name = "requested_by_account_id", nullable = false, updatable = false)
    private UUID requestedByAccountId;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected FacilityRequest() {}

    public FacilityRequest(Facility facility, Patient patient, Kind kind, String details, UUID requestedByAccountId) {
        this.facility = facility;
        this.patient = patient;
        this.kind = kind;
        this.details = details;
        this.requestedByAccountId = requestedByAccountId;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public UUID getId() { return id; }
    public Facility getFacility() { return facility; }
    public Patient getPatient() { return patient; }
    public Kind getKind() { return kind; }
    public Status getStatus() { return status; }
    public Medication getMedication() { return medication; }
    public RefillRequest getRefillRequest() { return refillRequest; }
    public Appointment getAppointment() { return appointment; }
    public String getDetails() { return details; }
    public String getResponseNote() { return responseNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void forRefill(Medication medication, RefillRequest refill) {
        this.medication = medication;
        this.refillRequest = refill;
    }

    public void forAppointment(Appointment appointment) {
        this.appointment = appointment;
    }

    public void answer(Status status, String note) {
        this.status = status;
        if (note != null) this.responseNote = note;
        this.updatedAt = Instant.now();
    }
}
