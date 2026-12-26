package com.MyChart.organizations;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationMemberRepository extends JpaRepository<OrganizationMember, UUID> {
    /**
     * An administrator's powers hold only while the membership is active, the organization is active, and the
     * account is an enabled doctor or staff account.
     */
    @Query("""
            select count(m) > 0 from OrganizationMember m
            where m.organization.id = :organizationId and m.account.id = :accountId and m.active = true
              and m.role = com.MyChart.organizations.OrganizationRole.ADMIN
              and m.organization.status = com.MyChart.models.FacilityStatus.ACTIVE
              and m.account.enabled = true
              and m.account.role in (com.MyChart.models.AccountRole.PROVIDER, com.MyChart.models.AccountRole.STAFF)
            """)
    boolean isActiveAdmin(@Param("organizationId") UUID organizationId, @Param("accountId") UUID accountId);

    @Query("""
            select count(m) > 0 from OrganizationMember m
            where m.organization.id = :organizationId and m.account.id = :accountId and m.active = true
              and m.role in (com.MyChart.organizations.OrganizationRole.ADMIN, com.MyChart.organizations.OrganizationRole.BILLING,
                com.MyChart.organizations.OrganizationRole.FRONT_DESK)
              and m.organization.status = com.MyChart.models.FacilityStatus.ACTIVE
              and m.account.enabled = true
              and m.account.role in (com.MyChart.models.AccountRole.PROVIDER, com.MyChart.models.AccountRole.STAFF)
            """)
    boolean canBill(@Param("organizationId") UUID organizationId, @Param("accountId") UUID accountId);

    @Query("""
            select m from OrganizationMember m join fetch m.organization
            where m.account.id = :accountId and m.active = true
              and m.organization.status = com.MyChart.models.FacilityStatus.ACTIVE
            order by m.organization.name
            """)
    List<OrganizationMember> activeFor(@Param("accountId") UUID accountId);

    @Query("""
            select m from OrganizationMember m join fetch m.account
            where m.organization.id = :organizationId and m.active = true
            order by m.account.email
            """)
    List<OrganizationMember> activeIn(@Param("organizationId") UUID organizationId);

    Optional<OrganizationMember> findByOrganization_IdAndAccount_Id(UUID organizationId, UUID accountId);

    Optional<OrganizationMember> findByIdAndOrganization_Id(UUID id, UUID organizationId);

    long countByOrganization_IdAndActiveTrueAndRole(UUID organizationId, OrganizationRole role);
}
