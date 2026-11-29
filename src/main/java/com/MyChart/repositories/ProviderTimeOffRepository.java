package com.MyChart.repositories;

import com.MyChart.models.ProviderTimeOff;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ProviderTimeOffRepository extends JpaRepository<ProviderTimeOff, UUID> {

    List<ProviderTimeOff> findByProvider_IdAndStartsAtLessThanAndEndsAtGreaterThan(
            UUID providerId,
            Instant dayEnd,
            Instant dayStart
    );
}
