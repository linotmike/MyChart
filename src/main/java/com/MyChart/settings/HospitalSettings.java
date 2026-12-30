package com.MyChart.settings;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** One hospital's own settings. Created with defaults the first time anyone reads them. */
@Entity
@Table(name = "hospital_settings")
public class HospitalSettings {
    @Id
    @Column(name = "organization_id")
    private UUID organizationId;
    /** Comma-separated department names; empty means every department. */
    @Column(length = 400)
    private String departments;
    @Column(name = "auto_number", nullable = false)
    private boolean autoNumber;
    @Column(name = "number_prefix", length = 12)
    private String numberPrefix;
    @Column(name = "next_number", nullable = false)
    private long nextNumber = 1;
    @Column(name = "receipt_name", length = 120)
    private String receiptName;
    @Column(name = "receipt_address", length = 200)
    private String receiptAddress;
    @Column(name = "receipt_phone", length = 40)
    private String receiptPhone;
    @Column(name = "receipt_tin", length = 20)
    private String receiptTin;
    @Column(name = "receipt_footer", length = 200)
    private String receiptFooter;
    /** Seven entries, Monday first, separated by ';': "08:00-17:00", or "" when closed. Null when not set. */
    @Column(name = "opening_hours", length = 300)
    private String openingHours;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected HospitalSettings() {}

    public HospitalSettings(UUID organizationId) {
        this.organizationId = organizationId;
        this.updatedAt = Instant.now();
    }

    public UUID getOrganizationId() { return organizationId; }
    public String getDepartments() { return departments; }
    public void setDepartments(String departments) { this.departments = departments; touch(); }
    public boolean isAutoNumber() { return autoNumber; }
    public void setAutoNumber(boolean autoNumber) { this.autoNumber = autoNumber; touch(); }
    public String getNumberPrefix() { return numberPrefix; }
    public void setNumberPrefix(String numberPrefix) { this.numberPrefix = numberPrefix; touch(); }
    public long getNextNumber() { return nextNumber; }
    public void setNextNumber(long nextNumber) { this.nextNumber = nextNumber; touch(); }
    public String getReceiptName() { return receiptName; }
    public String getReceiptAddress() { return receiptAddress; }
    public String getReceiptPhone() { return receiptPhone; }
    public String getReceiptTin() { return receiptTin; }
    public String getReceiptFooter() { return receiptFooter; }
    public void setReceipt(String name, String address, String phone, String tin, String footer) {
        this.receiptName = name; this.receiptAddress = address; this.receiptPhone = phone; this.receiptTin = tin; this.receiptFooter = footer;
        touch();
    }
    public String getOpeningHours() { return openingHours; }
    public void setOpeningHours(String openingHours) { this.openingHours = openingHours; touch(); }
    public Instant getUpdatedAt() { return updatedAt; }

    private void touch() { updatedAt = Instant.now(); }
}
