package com.MyChart.organizations;

import com.MyChart.models.Account;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * An existing doctor or staff account's place in an organization. Removing someone keeps the row, with who removed
 * them and when; adding them again reactivates it.
 */
@Entity
@Table(name = "organization_members")
public class OrganizationMember {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false, updatable = false)
    private Organization organization;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, updatable = false)
    private Account account;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrganizationRole role;
    @Column(nullable = false)
    private boolean active;
    @Column(name = "added_at", nullable = false)
    private Instant addedAt;
    @Column(name = "added_by_account_id")
    private UUID addedBy;
    @Column(name = "removed_at")
    private Instant removedAt;
    @Column(name = "removed_by_account_id")
    private UUID removedBy;

    protected OrganizationMember() {}

    public OrganizationMember(Organization organization, Account account, OrganizationRole role, UUID addedBy) {
        this.organization = organization;
        this.account = account;
        add(role, addedBy);
    }

    public void add(OrganizationRole role, UUID by) {
        this.role = role;
        this.active = true;
        this.addedAt = Instant.now();
        this.addedBy = by;
        this.removedAt = null;
        this.removedBy = null;
    }

    public void remove(UUID by) {
        this.active = false;
        this.removedAt = Instant.now();
        this.removedBy = by;
    }

    public UUID getId() { return id; }
    public Organization getOrganization() { return organization; }
    public Account getAccount() { return account; }
    public OrganizationRole getRole() { return role; }
    public void setRole(OrganizationRole role) { this.role = role; }
    public boolean isActive() { return active; }
    public Instant getAddedAt() { return addedAt; }
}
