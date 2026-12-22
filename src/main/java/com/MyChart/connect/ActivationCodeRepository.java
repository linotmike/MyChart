package com.MyChart.connect;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ActivationCodeRepository extends JpaRepository<ActivationCode, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ActivationCode c where c.codeHash = :hash")
    Optional<ActivationCode> findForUpdate(String hash);

    /** Issuing a new code retires the patient's earlier unused ones. */
    @Modifying
    @Query("update ActivationCode c set c.usedAt = :now where c.patient.id = :patientId and c.usedAt is null")
    int retire(UUID patientId, Instant now);
}
