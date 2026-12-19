package com.MyChart.models;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "provider_facility_affiliations")
@IdClass(ProviderFacilityAffiliation.Key.class)
public class ProviderFacilityAffiliation {
    @Id
    @Column(name = "provider_id", nullable = false)
    private UUID providerId;
    @Id
    @Column(name = "facility_id", nullable = false)
    private UUID facilityId;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ProviderFacilityAffiliation() {}

    public ProviderFacilityAffiliation(UUID providerId, UUID facilityId) {
        this.providerId = providerId;
        this.facilityId = facilityId;
        this.createdAt = Instant.now();
    }

    public UUID getProviderId() { return providerId; }
    public UUID getFacilityId() { return facilityId; }
    public Instant getCreatedAt() { return createdAt; }

    public static class Key implements Serializable {
        private UUID providerId;
        private UUID facilityId;

        public Key() {}

        public Key(UUID providerId, UUID facilityId) {
            this.providerId = providerId;
            this.facilityId = facilityId;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(providerId, key.providerId)
                    && Objects.equals(facilityId, key.facilityId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(providerId, facilityId);
        }
    }
}
