package com.MyChart.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "doctor_review_items")
public class DoctorReviewItem {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "provider_id", nullable = false)
    private Provider provider;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "appointment_id")
    private Appointment appointment;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false)
    private Account createdBy;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReviewPriority priority;
    @Column(nullable = false, length = 240)
    private String summary;
    @Column(length = 1000)
    private String details;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by")
    private Account reviewedBy;
    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    protected DoctorReviewItem() {}

    public DoctorReviewItem(Provider provider, Patient patient, Appointment appointment, Account creator,
            ReviewPriority priority, String summary, String details, Instant createdAt) {
        this.provider = provider;
        this.patient = patient;
        this.appointment = appointment;
        this.createdBy = creator;
        this.priority = priority;
        this.summary = summary;
        this.details = details;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public Provider getProvider() { return provider; }
    public Patient getPatient() { return patient; }
    public Appointment getAppointment() { return appointment; }
    public Account getCreatedBy() { return createdBy; }
    public ReviewPriority getPriority() { return priority; }
    public String getSummary() { return summary; }
    public String getDetails() { return details; }
    public Instant getCreatedAt() { return createdAt; }
    public Account getReviewedBy() { return reviewedBy; }
    public Instant getReviewedAt() { return reviewedAt; }
    public void review(Account reviewer, Instant at) {
        reviewedBy = reviewer;
        reviewedAt = at;
    }
}
