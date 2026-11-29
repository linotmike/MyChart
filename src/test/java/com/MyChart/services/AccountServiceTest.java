package com.MyChart.services;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.utils.PasswordHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private AccountRepository repository;
    private final PasswordHasher hasher = new PasswordHasher();
    private AccountService service;

    @BeforeEach
    void setUp() {
        service = new AccountService(repository, hasher);
    }

    @Test
    void bootstrapStoresOnlyAHashAndNormalizesEmail() {
        service.provisionPlatformAdministrator("Admin@Example.test", "synthetic password");
        ArgumentCaptor<Account> captor = ArgumentCaptor.forClass(Account.class);
        verify(repository).save(captor.capture());
        Account account = captor.getValue();
        assertEquals("admin@example.test", account.getEmail());
        assertEquals(AccountRole.PLATFORM_ADMIN, account.getRole());
        assertTrue(hasher.matches("synthetic password", account.getPasswordHash()));
    }

    @Test
    void bootstrapCannotOverwriteAnAccountOrAddAnotherAdministrator() {
        when(repository.findByEmail("admin@example.test")).thenReturn(Optional.of(
                new Account("admin@example.test", "existing hash", AccountRole.PLATFORM_ADMIN)));
        assertThrows(IllegalStateException.class,
                () -> service.provisionPlatformAdministrator("admin@example.test", "synthetic password"));
        when(repository.count()).thenReturn(1L);
        assertThrows(IllegalStateException.class,
                () -> service.provisionPlatformAdministrator("another@example.test", "synthetic password"));
        verify(repository, never()).save(any());
    }

    @Test
    void loginNormalizesEmailAndRejectsUnknownAccounts() {
        Account account = new Account("admin@example.test", "stored hash", AccountRole.PLATFORM_ADMIN);
        when(repository.findByEmail("admin@example.test")).thenReturn(Optional.of(account));
        var user = service.loadUserByUsername(" ADMIN@EXAMPLE.TEST ");
        assertEquals("admin@example.test", user.getUsername());
        assertEquals("ROLE_PLATFORM_ADMIN", user.getAuthorities().iterator().next().getAuthority());
        assertThrows(UsernameNotFoundException.class, () -> service.loadUserByUsername("unknown@example.test"));
    }
}
