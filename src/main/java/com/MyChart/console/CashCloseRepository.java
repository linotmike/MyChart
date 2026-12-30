package com.MyChart.console;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CashCloseRepository extends JpaRepository<CashClose, UUID> {
    Optional<CashClose> findByOrganizationIdAndAccountIdAndCloseDate(UUID organizationId, UUID accountId, LocalDate closeDate);

    List<CashClose> findByOrganizationIdAndCloseDateBetweenOrderByCloseDateDescClosedAtDesc(UUID organizationId, LocalDate from, LocalDate to);
}
