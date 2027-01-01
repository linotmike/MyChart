package com.MyChart.frontdesk;

import com.MyChart.models.Patient;
import com.MyChart.organizations.Organization;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A hospital's invitation for a patient it registered to open their MyChart account. */
@Entity
@Table(name = "patient_invitations")
public class PatientInvitation {
    public enum Channel { EMAIL, SMS }
    public static final int MAX_ATTEMPTS = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false, updatable = false)
    private Organization organization;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false, updatable = false)
    private Patient patient;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private Channel channel;
    /** For an email invitation, the address that must be used. Null for a text. */
    @Column(length = 254, updatable = false)
    private String email;
    @Column(name = "phone_last4", length = 4, updatable = false)
    private String phoneLast4;
    @Column(name = "token_hash", nullable = false, unique = true, length = 64, updatable = false)
    private String tokenHash;
    @Column(name = "invited_by", nullable = false, updatable = false)
    private UUID invitedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;
    @Column(name = "delivered_at")
    private Instant deliveredAt;
    @Column(name = "used_at")
    private Instant usedAt;
    @Column(name = "revoked_at")
    private Instant revokedAt;
    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    protected PatientInvitation() {}

    public PatientInvitation(Organization organization, Patient patient, Channel channel, String email, String phoneLast4,
                             String tokenHash, UUID invitedBy, Instant expiresAt) {
        this.organization = organization;
        this.patient = patient;
        this.channel = channel;
        this.email = email;
        this.phoneLast4 = phoneLast4;
        this.tokenHash = tokenHash;
        this.invitedBy = invitedBy;
        this.createdAt = Instant.now();
        this.expiresAt = expiresAt;
    }

    public boolean usable(Instant now) {
        return usedAt == null && revokedAt == null && deliveredAt != null && expiresAt.isAfter(now) && failedAttempts < MAX_ATTEMPTS;
    }

    public void delivered(Instant at) { deliveredAt = at; }
    public void revoke(Instant at) { if (revokedAt == null && usedAt == null) revokedAt = at; }
    public void consume(Instant at) { usedAt = at; }
    public void failedAttempt(Instant at) { if (++failedAttempts >= MAX_ATTEMPTS) revoke(at); }

    public UUID getId() { return id; }
    public Organization getOrganization() { return organization; }
    public Patient getPatient() { return patient; }
    public Channel getChannel() { return channel; }
    public String getEmail() { return email; }
    public String getPhoneLast4() { return phoneLast4; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public Instant getUsedAt() { return usedAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
