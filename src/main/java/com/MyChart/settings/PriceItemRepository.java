package com.MyChart.settings;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PriceItemRepository extends JpaRepository<PriceItem, UUID> {
    List<PriceItem> findByOrganizationIdOrderByNameAsc(UUID organizationId);

    Optional<PriceItem> findByIdAndOrganizationId(UUID id, UUID organizationId);

    boolean existsByOrganizationIdAndNameIgnoreCase(UUID organizationId, String name);

    long countByOrganizationId(UUID organizationId);
}
