package com.MyChart.repositories;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {
    Optional<Account> findByEmail(String email);

    boolean existsByRoleAndEnabledTrue(AccountRole role);

    Optional<Account> findFirstByRoleAndEnabledTrueOrderByEmailAsc(AccountRole role);
}
