package com.MyChart.pharmacy;

import com.MyChart.models.Facility;
import com.MyChart.models.Medication;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * An electronic prescription sent to a pharmacy. The medication's name, dose and instructions are copied when it is
 * sent, so later chart edits do not change what the pharmacy was asked to dispense.
 */
@Entity
@Table(name = "pharmacy_orders")
public class PharmacyOrder {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Version
    private long version;
    @Column(name = "serial_number", nullable = false, length = 24, updatable = false)
    private String serialNumber;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "medication_id", nullable = false, updatable = false)
    private Medication medication;
    /** The medication while this order is open; a unique constraint allows one open order per medication. */
    @Column(name = "open_medication_id")
    private UUID openMedicationId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pharmacy_id", nullable = false, updatable = false)
    private Facility pharmacy;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "prescriber_id", updatable = false)
    private Provider prescriber;
    @Column(name = "medication_name", nullable = false, length = 120, updatable = false)
    private String medicationName;
    @Column(nullable = false, length = 80, updatable = false)
    private String dose;
    @Column(nullable = false, length = 300, updatable = false)
    private String instructions;
    /** A repeat of a medication already dispensed, which uses one of the prescriber's refills. */
    @Column(nullable = false, updatable = false)
    private boolean refill;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PharmacyOrderStatus status = PharmacyOrderStatus.SENT;
    @Column(name = "price_santim")
    private Long priceSantim;
    @Column(name = "pharmacy_note", length = 300)
    private String pharmacyNote;
    @Column(name = "pickup_code", length = 6)
    private String pickupCode;
    @Column(name = "sent_by_account_id", nullable = false, updatable = false)
    private UUID sentBy;
    @Column(name = "sent_at", nullable = false, updatable = false)
    private Instant sentAt;
    @Column(name = "accepted_at")
    private Instant acceptedAt;
    @Column(name = "ready_at")
    private Instant readyAt;
    @Column(name = "closed_at")
    private Instant closedAt;
    @Column(name = "closed_by_account_id")
    private UUID closedBy;
    /** The pharmacy's bill for this prescription, when the pharmacy bills in MyChart. */
    @Column(name = "bill_id")
    private UUID billId;

    protected PharmacyOrder() {}

    public PharmacyOrder(String serialNumber, Medication medication, Facility pharmacy, boolean refill, UUID sentBy) {
        this.serialNumber = serialNumber;
        this.patient = medication.getPatient();
        this.medication = medication;
        this.openMedicationId = medication.getId();
        this.pharmacy = pharmacy;
        this.prescriber = medication.getPrescribedBy();
        this.medicationName = medication.getName();
        this.dose = medication.getDose();
        this.instructions = medication.getInstructions();
        this.refill = refill;
        this.sentBy = sentBy;
        this.sentAt = Instant.now();
    }

    void accept(long priceSantim, String note, Instant at) {
        this.status = PharmacyOrderStatus.ACCEPTED;
        this.priceSantim = priceSantim;
        this.pharmacyNote = note;
        this.acceptedAt = at;
    }

    void ready(String pickupCode, Instant at) {
        this.status = PharmacyOrderStatus.READY;
        this.pickupCode = pickupCode;
        this.readyAt = at;
    }

    void close(PharmacyOrderStatus outcome, String note, UUID by, Instant at) {
        this.status = outcome;
        if (note != null) this.pharmacyNote = note;
        this.closedBy = by;
        this.closedAt = at;
        this.openMedicationId = null;
    }

    public UUID getId() { return id; }
    public String getSerialNumber() { return serialNumber; }
    public Patient getPatient() { return patient; }
    public Medication getMedication() { return medication; }
    public Facility getPharmacy() { return pharmacy; }
    public Provider getPrescriber() { return prescriber; }
    public String getMedicationName() { return medicationName; }
    public String getDose() { return dose; }
    public String getInstructions() { return instructions; }
    public boolean isRefill() { return refill; }
    public PharmacyOrderStatus getStatus() { return status; }
    public Long getPriceSantim() { return priceSantim; }
    public String getPharmacyNote() { return pharmacyNote; }
    public String getPickupCode() { return pickupCode; }
    public Instant getSentAt() { return sentAt; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public Instant getReadyAt() { return readyAt; }
    public Instant getClosedAt() { return closedAt; }
    public UUID getBillId() { return billId; }
    void billedAs(UUID billId) { this.billId = billId; }
}
