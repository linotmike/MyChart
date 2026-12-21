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

/**
 * Someone allowed to act for a patient from their own account, such as a parent for a child. Starts as an emailed
 * invitation, becomes active when accepted, and ends when revoked. Rows are kept for the record.
 */
@Entity
@Table(name = "patient_proxies")
public class PatientProxy {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "proxy_account_id")
    private Account proxyAccount;
    @Column(name = "invited_email", nullable = false, length = 254, updatable = false)
    private String invitedEmail;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private ProxyRelationship relationship;
    @Column(name = "token_hash", length = 64)
    private String tokenHash;
    @Column(name = "granted_by_account_id", nullable = false, updatable = false)
    private UUID grantedByAccountId;
    @Column(name = "invited_at", nullable = false, updatable = false)
    private Instant invitedAt;
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;
    @Column(name = "accepted_at")
    private Instant acceptedAt;
    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected PatientProxy() {}

    public PatientProxy(Patient patient, String invitedEmail, ProxyRelationship relationship, String tokenHash,
                        UUID grantedByAccountId, Instant at, Instant expiresAt) {
        this.patient = patient;
        this.invitedEmail = invitedEmail;
        this.relationship = relationship;
        this.tokenHash = tokenHash;
        this.grantedByAccountId = grantedByAccountId;
        this.invitedAt = at;
        this.expiresAt = expiresAt;
    }

    public boolean isActive() {
        return acceptedAt != null && revokedAt == null;
    }

    public boolean isPendingAt(Instant at) {
        return acceptedAt == null && revokedAt == null && expiresAt.isAfter(at);
    }

    public void accept(Account account, Instant at) {
        this.proxyAccount = account;
        this.acceptedAt = at;
        this.tokenHash = null;
    }

    public void revoke(Instant at) {
        if (revokedAt == null) revokedAt = at;
        this.tokenHash = null;
    }

    public UUID getId() { return id; }
    public Patient getPatient() { return patient; }
    public Account getProxyAccount() { return proxyAccount; }
    public String getInvitedEmail() { return invitedEmail; }
    public ProxyRelationship getRelationship() { return relationship; }
    public UUID getGrantedByAccountId() { return grantedByAccountId; }
    public Instant getInvitedAt() { return invitedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
