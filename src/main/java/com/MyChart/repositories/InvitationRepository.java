package com.MyChart.repositories;

import com.MyChart.models.Invitation;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InvitationRepository extends JpaRepository<Invitation, UUID> {
    @Query("select i.provider.id from Invitation i where i.tokenHash = :hash")
    Optional<UUID> findProviderIdByTokenHash(@Param("hash") String hash);
    Optional<Invitation> findByTokenHash(String hash);
    List<Invitation> findByPatient_IdAndUsedAtIsNullAndRevokedAtIsNull(UUID patientId);
    List<Invitation> findByProvider_IdAndEmailAndUsedAtIsNullAndRevokedAtIsNull(UUID providerId, String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invitation i where i.tokenHash = :hash")
    Optional<Invitation> findForUpdate(@Param("hash") String hash);
}
