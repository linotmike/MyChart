package com.MyChart.repositories;

import com.MyChart.models.Facility;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface FacilityRepository extends JpaRepository<Facility, UUID>, JpaSpecificationExecutor<Facility> {
    boolean existsByLicenseNumberIgnoreCase(String licenseNumber);

    boolean existsByLicenseNumberIgnoreCaseAndIdNot(String licenseNumber, UUID id);

    java.util.List<Facility> findByOrganization_IdOrderByNameAsc(UUID organizationId);

    long countByOrganization_Id(UUID organizationId);
}
