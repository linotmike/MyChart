package com.MyChart.queue;

import com.MyChart.models.Appointment;
import com.MyChart.models.Facility;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import com.MyChart.organizations.Organization;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One patient's place in a facility's queue for a day. */
@Entity
@Table(name = "queue_entries")
public class QueueEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Version
    private long version;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false, updatable = false)
    private Organization organization;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "facility_id", nullable = false, updatable = false)
    private Facility facility;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @Column(name = "queue_date", nullable = false, updatable = false)
    private LocalDate queueDate;
    @Column(name = "queue_number", nullable = false, updatable = false)
    private int queueNumber;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Department department;
    @Column(length = 200)
    private String reason;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requested_provider_id")
    private Provider requestedProvider;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "provider_id")
    private Provider provider;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "appointment_id", updatable = false)
    private Appointment appointment;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private QueueStatus status = QueueStatus.WAITING;
    /** facility, day and patient while the entry is open: one open place per patient per facility per day. */
    @Column(name = "open_patient_key", length = 100)
    private String openPatientKey;
    @Column(name = "checked_in_at", nullable = false, updatable = false)
    private Instant checkedInAt;
    @Column(name = "checked_in_by_account_id", nullable = false, updatable = false)
    private UUID checkedInBy;
    @Column(name = "called_at")
    private Instant calledAt;
    @Column(name = "finished_at")
    private Instant finishedAt;

    protected QueueEntry() {}

    public QueueEntry(Organization organization, Facility facility, Patient patient, LocalDate day, int number,
                      Department department, String reason, Provider requested, Appointment appointment, UUID by) {
        this.organization = organization;
        this.facility = facility;
        this.patient = patient;
        this.queueDate = day;
        this.queueNumber = number;
        this.department = department;
        this.reason = reason;
        this.requestedProvider = requested;
        this.appointment = appointment;
        this.checkedInBy = by;
        this.checkedInAt = Instant.now();
        this.openPatientKey = facility.getId() + ":" + day + ":" + patient.getId();
    }

    void call(Provider doctor, Instant at) {
        status = QueueStatus.WITH_DOCTOR;
        provider = doctor;
        calledAt = at;
    }

    void backToWaiting() {
        status = QueueStatus.WAITING;
        provider = null;
        calledAt = null;
    }

    void finish(QueueStatus outcome, Instant at) {
        status = outcome;
        finishedAt = at;
        openPatientKey = null;
    }

    public UUID getId() { return id; }
    public Organization getOrganization() { return organization; }
    public Facility getFacility() { return facility; }
    public Patient getPatient() { return patient; }
    public LocalDate getQueueDate() { return queueDate; }
    public int getQueueNumber() { return queueNumber; }
    public Department getDepartment() { return department; }
    public String getReason() { return reason; }
    public Provider getRequestedProvider() { return requestedProvider; }
    public Provider getProvider() { return provider; }
    public Appointment getAppointment() { return appointment; }
    public QueueStatus getStatus() { return status; }
    public Instant getCheckedInAt() { return checkedInAt; }
    public Instant getCalledAt() { return calledAt; }
    public Instant getFinishedAt() { return finishedAt; }
}
