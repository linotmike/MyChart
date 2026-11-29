package com.MyChart.models;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "staff_memberships", uniqueConstraints =
        @UniqueConstraint(name = "uk_staff_membership", columnNames = {"provider_id", "staff_id"}))
public class StaffMembership {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "provider_id", nullable = false)
    private Provider provider;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "staff_id", nullable = false)
    private Account staff;

    protected StaffMembership() {}

    public StaffMembership(Provider provider, Account staff) {
        this.provider = provider;
        this.staff = staff;
    }

    public Provider getProvider() {
        return provider;
    }

    public Account getStaff() {
        return staff;
    }
}
