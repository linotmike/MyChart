package com.MyChart.services;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.utils.PasswordHasher;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import com.MyChart.utils.EmailAddresses;

@Service
@Validated
public class AccountService implements UserDetailsService {

    private final AccountRepository accountRepository;
    private final PasswordHasher passwordHasher;

    public AccountService(AccountRepository accountRepository, PasswordHasher passwordHasher) {
        this.accountRepository = accountRepository;
        this.passwordHasher = passwordHasher;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String email) {
        Account account = accountRepository.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
        return User.withUsername(account.getEmail())
                .password(account.getPasswordHash())
                .roles(account.getRole().name())
                .disabled(!account.isEnabled())
                .accountLocked(account.isLockedAt(java.time.Instant.now()))
                .build();
    }

    @Transactional
    public Account createProviderApplicant(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 12) String password
    ) {
        if (!accountRepository.existsByRoleAndEnabledTrue(AccountRole.PLATFORM_ADMIN)) {
            throw new ConflictException("Provision the local platform administrator before accepting applications");
        }
        String normalizedEmail = normalizeEmail(email);
        if (accountRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new ConflictException("An account or application already exists for this email");
        }
        return accountRepository.saveAndFlush(new Account(
                normalizedEmail, passwordHasher.hash(password), AccountRole.PROVIDER, false));
    }

    @Transactional
    public void provisionPlatformAdministrator(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 12) String password
    ) {
        String normalizedEmail = normalizeEmail(email);
        if (accountRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new IllegalStateException("Bootstrap account already exists; remove bootstrap settings");
        }
        if (accountRepository.count() != 0) {
            throw new IllegalStateException("Bootstrap is allowed only before any accounts exist");
        }
        accountRepository.save(new Account(
                normalizedEmail, passwordHasher.hash(password), AccountRole.PLATFORM_ADMIN));
    }

    private String normalizeEmail(String email) {
        return EmailAddresses.normalize(email);
    }

    @Transactional
    public void provisionPlatformAdministrators(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 12) String password,
            @NotBlank @Email @Size(max = 254) String cofounderEmail,
            @NotBlank @Size(min = 12) String cofounderPassword
    ) {
        String secondEmail = normalizeEmail(cofounderEmail);
        if (normalizeEmail(email).equals(secondEmail)) {
            throw new IllegalStateException("Founder bootstrap emails must be different");
        }
        provisionPlatformAdministrator(email, password);
        accountRepository.save(new Account(secondEmail, passwordHasher.hash(cofounderPassword), AccountRole.PLATFORM_ADMIN));
    }
}
