package com.MyChart.connect;

import com.MyChart.models.Facility;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A connected facility's EMR (or its integration engine). It signs in with a key; only a SHA-256 hash is kept. */
@Entity
@Table(name = "integration_clients")
public class IntegrationClient {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "facility_id", nullable = false, updatable = false)
    private Facility facility;
    @Column(nullable = false, length = 80)
    private String name;
    @Column(name = "key_hash", nullable = false, length = 64, unique = true, updatable = false)
    private String keyHash;
    @Column(name = "key_prefix", nullable = false, length = 16, updatable = false)
    private String keyPrefix;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "last_used_at")
    private Instant lastUsedAt;
    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected IntegrationClient() {}

    public IntegrationClient(Facility facility, String name, String keyHash, String keyPrefix, Instant createdAt) {
        this.facility = facility;
        this.name = name;
        this.keyHash = keyHash;
        this.keyPrefix = keyPrefix;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public Facility getFacility() { return facility; }
    public String getName() { return name; }
    public String getKeyPrefix() { return keyPrefix; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(Instant lastUsedAt) { this.lastUsedAt = lastUsedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public void setRevokedAt(Instant revokedAt) { this.revokedAt = revokedAt; }
    public boolean isActive() { return revokedAt == null; }
}
