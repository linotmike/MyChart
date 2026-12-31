package com.MyChart.frontdesk;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PatientInvitationRepository extends JpaRepository<PatientInvitation, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from PatientInvitation i join fetch i.patient join fetch i.organization where i.tokenHash = :hash")
    Optional<PatientInvitation> findForUpdate(@Param("hash") String hash);

    @Query("select i from PatientInvitation i join fetch i.organization where i.tokenHash = :hash")
    Optional<PatientInvitation> findByTokenHash(@Param("hash") String hash);

    @Query("""
            select i from PatientInvitation i where i.patient.id = :patientId and i.usedAt is null and i.revokedAt is null
            """)
    List<PatientInvitation> openFor(@Param("patientId") UUID patientId);

    @Query("""
            select i from PatientInvitation i where i.patient.id = :patientId and i.organization.id = :organizationId
              and i.usedAt is null and i.revokedAt is null and i.deliveredAt is not null and i.expiresAt > :now
            order by i.createdAt desc
            """)
    List<PatientInvitation> pending(@Param("organizationId") UUID organizationId, @Param("patientId") UUID patientId,
                                    @Param("now") Instant now);

    long countByPatient_IdAndCreatedAtAfter(UUID patientId, Instant after);
}
