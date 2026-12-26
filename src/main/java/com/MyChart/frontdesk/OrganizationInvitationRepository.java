package com.MyChart.frontdesk;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationInvitationRepository extends JpaRepository<OrganizationInvitation, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from OrganizationInvitation i where i.tokenHash = :hash")
    Optional<OrganizationInvitation> lockByTokenHash(@Param("hash") String hash);

    @Query("""
            select i from OrganizationInvitation i where i.organization.id = :organizationId and i.email = :email
              and i.usedAt is null and i.revokedAt is null
            """)
    List<OrganizationInvitation> findOpen(@Param("organizationId") UUID organizationId, @Param("email") String email);

    @Query("""
            select i from OrganizationInvitation i where i.organization.id = :organizationId
              and i.usedAt is null and i.revokedAt is null and i.expiresAt > :now
            order by i.createdAt desc
            """)
    List<OrganizationInvitation> findPending(@Param("organizationId") UUID organizationId, @Param("now") java.time.Instant now);
}
