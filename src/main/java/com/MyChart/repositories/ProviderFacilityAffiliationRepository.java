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

    /** Active hospitals and clinics where this doctor works. */
    @org.springframework.data.jpa.repository.Query("""
            select f from com.MyChart.models.Facility f, ProviderFacilityAffiliation a where a.facilityId = f.id
              and a.providerId = :providerId and f.status = com.MyChart.models.FacilityStatus.ACTIVE
              and f.type <> com.MyChart.models.FacilityType.PHARMACY
            order by f.name
            """)
    List<com.MyChart.models.Facility> workplacesOf(@org.springframework.data.repository.query.Param("providerId") UUID providerId);
}
