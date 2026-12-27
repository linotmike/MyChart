package com.MyChart.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "patients")
public class Patient {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "given_name", nullable = false, length = 100)
    private String givenName;

    @Column(name = "family_name", nullable = false, length = 100)
    private String familyName;

    @Column(name = "date_of_birth", nullable = false)
    private LocalDate dateOfBirth;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    /** 12-digit Fayda number, unique across all patients. */
    @Column(name = "national_id", length = 12, unique = true)
    private String nationalId;

    /** E.164, e.g. +251911234567. Not unique: families often share a phone. */
    @Column(name = "phone_number", length = 16)
    private String phoneNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "owner_provider_id")
    private Provider owner;
    /** Set when this record was linked into another one; it then stays only so the link can be undone. */
    @Column(name = "merged_into_id")
    private java.util.UUID mergedIntoId;

    /** The patient agreed to text messages at {@link #smsOptInAt}. Reset when the phone number changes. */
    @Column(name = "sms_opt_in", nullable = false)
    private boolean smsOptIn;

    @Column(name = "sms_opt_in_at")
    private java.time.Instant smsOptInAt;

    /** Language of text messages: "en" or "am". */
    @Column(name = "preferred_language", nullable = false, length = 2)
    private String preferredLanguage = "en";

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", unique = true)
    private Account account;
    /** The pharmacy the patient chose; prescriptions go here unless they pick another. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "preferred_pharmacy_id")
    private Facility preferredPharmacy;

    public Patient() {
    }

    @PrePersist
    void setCreatedAt() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now(ZoneOffset.UTC);
        }
    }

    public UUID getId() {
        return id;
    }

    public String getGivenName() {
        return givenName;
    }

    public void setGivenName(String givenName) {
        this.givenName = givenName;
    }

    public String getFamilyName() {
        return familyName;
    }

    public void setFamilyName(String familyName) {
        this.familyName = familyName;
    }

    public LocalDate getDateOfBirth() {
        return dateOfBirth;
    }

    public void setDateOfBirth(LocalDate dateOfBirth) {
        this.dateOfBirth = dateOfBirth;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public Provider getOwner() {
        return owner;
    }

    public void setOwner(Provider owner) {
        this.owner = owner;
    }

    public Account getAccount() {
        return account;
    }

    public void setAccount(Account account) {
        this.account = account;
    }

    public String getNationalId() {
        return nationalId;
    }

    public void setNationalId(String nationalId) {
        this.nationalId = nationalId;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

    public boolean isSmsOptIn() {
        return smsOptIn;
    }

    public java.time.Instant getSmsOptInAt() {
        return smsOptInAt;
    }

    public void setSmsOptIn(boolean optIn, java.time.Instant at) {
        this.smsOptIn = optIn;
        this.smsOptInAt = optIn ? at : null;
    }

    public String getPreferredLanguage() {
        return preferredLanguage;
    }

    public void setPreferredLanguage(String preferredLanguage) {
        this.preferredLanguage = preferredLanguage;
    }

    /** True if texts may go to this patient now. */
    public boolean textable() {
        return smsOptIn && phoneNumber != null;
    }

    public java.util.UUID getMergedIntoId() { return mergedIntoId; }
    public void setMergedIntoId(java.util.UUID mergedIntoId) { this.mergedIntoId = mergedIntoId; }

    public Facility getPreferredPharmacy() { return preferredPharmacy; }
    public void setPreferredPharmacy(Facility preferredPharmacy) { this.preferredPharmacy = preferredPharmacy; }
}
