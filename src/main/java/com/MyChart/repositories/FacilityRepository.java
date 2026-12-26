package com.MyChart.repositories;

import com.MyChart.models.Facility;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface FacilityRepository extends JpaRepository<Facility, UUID>, JpaSpecificationExecutor<Facility> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select f from Facility f where f.id = :id")
    java.util.Optional<Facility> lock(@org.springframework.data.repository.query.Param("id") UUID id);

    boolean existsByLicenseNumberIgnoreCase(String licenseNumber);

    boolean existsByLicenseNumberIgnoreCaseAndIdNot(String licenseNumber, UUID id);

    boolean existsByRegisterIdIgnoreCase(String registerId);

    boolean existsByRegisterIdIgnoreCaseAndIdNot(String registerId, UUID id);

    java.util.List<Facility> findByOrganization_IdOrderByNameAsc(UUID organizationId);

    long countByOrganization_Id(UUID organizationId);

    @org.springframework.data.jpa.repository.Query("""
            select f from Facility f where f.status = com.MyChart.models.FacilityStatus.ACTIVE
            and exists (select m.id from OrganizationMember m where m.organization = f.organization
              and m.account.id = :accountId and m.active = true and m.account.enabled = true
              and m.organization.status = com.MyChart.models.FacilityStatus.ACTIVE
              and m.role in (com.MyChart.organizations.OrganizationRole.ADMIN, com.MyChart.organizations.OrganizationRole.BILLING,
                com.MyChart.organizations.OrganizationRole.FRONT_DESK))
            order by f.name
            """)
    java.util.List<Facility> billableFor(@org.springframework.data.repository.query.Param("accountId") UUID accountId);
}
