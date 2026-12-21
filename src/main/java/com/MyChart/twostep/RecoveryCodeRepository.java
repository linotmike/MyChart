package com.MyChart.twostep;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface RecoveryCodeRepository extends JpaRepository<RecoveryCode, UUID> {
    List<RecoveryCode> findByAccountIdAndUsedAtIsNull(UUID accountId);

    long countByAccountIdAndUsedAtIsNull(UUID accountId);

    @Modifying
    @Query("delete from RecoveryCode r where r.accountId = :accountId")
    void deleteByAccount(UUID accountId);
}
