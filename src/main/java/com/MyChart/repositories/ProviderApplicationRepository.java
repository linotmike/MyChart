package com.MyChart.repositories;

import com.MyChart.models.ProviderApplication;
import com.MyChart.models.ProviderApplicationStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ProviderApplicationRepository extends JpaRepository<ProviderApplication, UUID> {

    Page<ProviderApplication> findByStatus(ProviderApplicationStatus status, Pageable pageable);

    java.util.Optional<ProviderApplication> findByAccount_Id(java.util.UUID accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ProviderApplication a where a.id = :id")
    Optional<ProviderApplication> findByIdForUpdate(@Param("id") UUID id);
}
