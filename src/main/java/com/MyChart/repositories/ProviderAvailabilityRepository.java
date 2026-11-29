package com.MyChart.repositories;

import com.MyChart.models.ProviderAvailability;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.DayOfWeek;
import java.util.List;
import java.util.UUID;

public interface ProviderAvailabilityRepository extends JpaRepository<ProviderAvailability, UUID> {

    List<ProviderAvailability> findByProvider_IdOrderByDayOfWeekAscStartTimeAsc(UUID providerId);

    List<ProviderAvailability> findByProvider_IdAndDayOfWeekOrderByStartTimeAsc(
            UUID providerId,
            DayOfWeek dayOfWeek
    );

    void deleteByProvider_Id(UUID providerId);
}
