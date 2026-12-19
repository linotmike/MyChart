package com.MyChart.repositories;

import com.MyChart.models.Provider;
import com.MyChart.models.ProviderFacilityAffiliation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface ProviderFacilityAffiliationRepository
        extends JpaRepository<ProviderFacilityAffiliation, ProviderFacilityAffiliation.Key> {

    @Query("""
            select p from Provider p, ProviderFacilityAffiliation a
            where a.providerId = p.id and a.facilityId = :facilityId
            order by p.displayName
            """)
    List<Provider> providersAt(UUID facilityId);
}
