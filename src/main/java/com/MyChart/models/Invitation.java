package com.MyChart.models;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "invitations")
public class Invitation {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "provider_id", nullable = false)
    private Provider provider;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "patient_id")
    private Patient patient;
    @Column(nullable = false, length = 254)
    private String email;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private AccountRole role;
    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "delivered_at")
    private Instant deliveredAt;
    @Column(name = "used_at")
    private Instant usedAt;
    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected Invitation() {}

    public Invitation(Provider provider, Patient patient, String email, AccountRole role, String tokenHash,
            Instant expiresAt) {
        this.provider = provider;
        this.patient = patient;
        this.email = email;
        this.role = role;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public UUID getId() { return id; }
    public Provider getProvider() { return provider; }
    public Patient getPatient() { return patient; }
    public String getEmail() { return email; }
    public AccountRole getRole() { return role; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public Instant getUsedAt() { return usedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public void markDelivered(Instant now) { deliveredAt = now; }
    public void consume(Instant now) { usedAt = now; }
    public void revoke(Instant now) { revokedAt = now; }
}
