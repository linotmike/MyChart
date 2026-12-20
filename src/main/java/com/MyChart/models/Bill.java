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
import java.time.LocalDate;
import java.util.UUID;

/** What a patient owes. Amounts are whole santim (1/100 birr). A bill is never deleted: it is paid or voided. */
@Entity
@Table(name = "bills")
public class Bill {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "facility_id", updatable = false)
    private Facility facility;
    @Column(name = "issued_by_account_id", nullable = false, updatable = false)
    private UUID issuedByAccountId;
    @Column(name = "issuer_name", nullable = false, length = 120, updatable = false)
    private String issuerName;
    @Column(nullable = false, length = 200, updatable = false)
    private String description;
    @Column(name = "service_date", nullable = false, updatable = false)
    private LocalDate serviceDate;
    @Column(name = "due_date", nullable = false, updatable = false)
    private LocalDate dueDate;
    @Column(name = "amount_santim", nullable = false, updatable = false)
    private long amountSantim;
    @Column(nullable = false, length = 3, updatable = false)
    private String currency = "ETB";
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BillStatus status = BillStatus.DUE;
    @Column(name = "receipt_number", length = 20)
    private String receiptNumber;
    @Column(name = "paid_at")
    private Instant paidAt;
    @Column(name = "void_reason", length = 200)
    private String voidReason;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Bill() {}

    public Bill(Patient patient, Facility facility, UUID issuedByAccountId, String issuerName, String description,
                LocalDate serviceDate, LocalDate dueDate, long amountSantim) {
        this.patient = patient;
        this.facility = facility;
        this.issuedByAccountId = issuedByAccountId;
        this.issuerName = issuerName;
        this.description = description;
        this.serviceDate = serviceDate;
        this.dueDate = dueDate;
        this.amountSantim = amountSantim;
        this.createdAt = Instant.now();
    }

    public void markPaid(String receiptNumber, Instant at) {
        if (status != BillStatus.DUE) throw new IllegalStateException("Bill is not due");
        this.status = BillStatus.PAID;
        this.receiptNumber = receiptNumber;
        this.paidAt = at;
    }

    public void voidBill(String reason) {
        if (status != BillStatus.DUE) throw new IllegalStateException("Bill is not due");
        this.status = BillStatus.VOID;
        this.voidReason = reason;
    }

    public UUID getId() { return id; }
    public Patient getPatient() { return patient; }
    public Facility getFacility() { return facility; }
    public UUID getIssuedByAccountId() { return issuedByAccountId; }
    public String getIssuerName() { return issuerName; }
    public String getDescription() { return description; }
    public LocalDate getServiceDate() { return serviceDate; }
    public LocalDate getDueDate() { return dueDate; }
    public long getAmountSantim() { return amountSantim; }
    public String getCurrency() { return currency; }
    public BillStatus getStatus() { return status; }
    public String getReceiptNumber() { return receiptNumber; }
    public Instant getPaidAt() { return paidAt; }
    public String getVoidReason() { return voidReason; }
    public Instant getCreatedAt() { return createdAt; }
}
