package com.MyChart.twostep;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface TwoStepRepository extends JpaRepository<TwoStep, UUID> {
    /** Locked, so two requests with the same code cannot both pass the replay check. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TwoStep t where t.accountId = :accountId")
    Optional<TwoStep> findForUpdate(UUID accountId);
}
