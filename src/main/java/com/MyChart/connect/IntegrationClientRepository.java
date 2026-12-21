package com.MyChart.connect;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IntegrationClientRepository extends JpaRepository<IntegrationClient, UUID> {
    Optional<IntegrationClient> findByKeyHash(String keyHash);

    List<IntegrationClient> findByFacility_IdOrderByCreatedAtDesc(UUID facilityId);
}
