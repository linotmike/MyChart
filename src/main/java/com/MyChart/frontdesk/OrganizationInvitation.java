package com.MyChart.frontdesk;

import com.MyChart.organizations.Organization;
import com.MyChart.organizations.OrganizationRole;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** An emailed, single-use invitation to join an organization's staff with a role. */
@Entity
@Table(name = "organization_invitations")
public class OrganizationInvitation {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false, updatable = false)
    private Organization organization;
    @Column(nullable = false, length = 254, updatable = false)
    private String email;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private OrganizationRole role;
    @Column(name = "token_hash", nullable = false, length = 64, updatable = false)
    private String tokenHash;
    @Column(name = "invited_by_account_id", nullable = false, updatable = false)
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
    /** For a doctor invited by their hospital: the name, the licence number the hospital checked, and where they work. */
    @Column(name = "display_name", length = 120, updatable = false)
    private String displayName;
    @Column(name = "license_number", length = 60, updatable = false)
    private String licenseNumber;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "facility_id", updatable = false)
    private com.MyChart.models.Facility facility;

    protected OrganizationInvitation() {}

    public OrganizationInvitation(Organization organization, String email, OrganizationRole role, String tokenHash,
                                  UUID invitedBy, Instant expiresAt) {
        this.organization = organization;
        this.email = email;
        this.role = role;
        this.tokenHash = tokenHash;
        this.invitedBy = invitedBy;
        this.createdAt = Instant.now();
        this.expiresAt = expiresAt;
    }

    public boolean open(Instant now) {
        return usedAt == null && revokedAt == null && deliveredAt != null && expiresAt.isAfter(now);
    }
    /** Marks this invitation as the hospital vouching for a doctor. */
    public OrganizationInvitation forDoctor(String displayName, String licenseNumber, com.MyChart.models.Facility facility) {
        this.displayName = displayName;
        this.licenseNumber = licenseNumber;
        this.facility = facility;
        return this;
    }
    public boolean isDoctor() { return displayName != null && facility != null; }
    public String getDisplayName() { return displayName; }
    public String getLicenseNumber() { return licenseNumber; }
    public com.MyChart.models.Facility getFacility() { return facility; }
    public void delivered(Instant at) { this.deliveredAt = at; }
    public void use(Instant at) { this.usedAt = at; }
    public void revoke(Instant at) { if (usedAt == null && revokedAt == null) this.revokedAt = at; }

    public UUID getId() { return id; }
    public Organization getOrganization() { return organization; }
    public String getEmail() { return email; }
    public OrganizationRole getRole() { return role; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public UUID getInvitedBy() { return invitedBy; }
}
