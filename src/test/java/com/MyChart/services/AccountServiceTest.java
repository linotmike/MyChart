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
import org.springframework.mock.env.MockEnvironment;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
    private final MockEnvironment environment = new MockEnvironment();
    private AccountService service;

    @BeforeEach
    void setUp() {
        service = new AccountService(repository, hasher, environment);
    }

    @Test
    void privateStagingAllowsNonblankShortFounderPasswords() {
        environment.setActiveProfiles("staging");
        service.provisionPlatformAdministrators("owner@example.test", "o", "cofounder@example.test", "c");
        ArgumentCaptor<Account> captor = ArgumentCaptor.forClass(Account.class);
        verify(repository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertTrue(hasher.matches("o", captor.getAllValues().get(0).getPasswordHash()));
        assertTrue(hasher.matches("c", captor.getAllValues().get(1).getPasswordHash()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "prod", "local", "staging,prod", "staging,local"})
    void otherProfilesStillRejectShortFounderPasswordsBeforeSaving(String profiles) {
        if (!profiles.isEmpty()) environment.setActiveProfiles(profiles.split(","));
        assertThrows(IllegalArgumentException.class,
                () -> service.provisionPlatformAdministrator("owner@example.test", "12345678901"));
        assertThrows(IllegalArgumentException.class,
                () -> service.provisionPlatformAdministrators("owner@example.test", "synthetic-owner-password",
                        "cofounder@example.test", "c"));
        verify(repository, never()).save(any());
    }

    @Test
    void productionAcceptsTheExistingTwelveCharacterMinimum() {
        environment.setActiveProfiles("prod");
        service.provisionPlatformAdministrator("owner@example.test", "123456789012");
        verify(repository).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void privateStagingRejectsInvalidSecondPasswordBeforeSaving(String password) {
        environment.setActiveProfiles("staging");
        assertThrows(IllegalArgumentException.class,
                () -> service.provisionPlatformAdministrators("owner@example.test", "o",
                        "cofounder@example.test", password));
        verify(repository, never()).save(any());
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
    void bothFoundersCanBeProvisionedTogetherButNotIntoAnExistingDatabase() {
        service.provisionPlatformAdministrators("OWNER@example.test", "synthetic-owner-password",
                "COFOUNDER@example.test", "synthetic-cofounder-password");
        ArgumentCaptor<Account> captor = ArgumentCaptor.forClass(Account.class);
        verify(repository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertEquals(java.util.List.of("owner@example.test", "cofounder@example.test"),
                captor.getAllValues().stream().map(Account::getEmail).toList());
        assertTrue(captor.getAllValues().stream().allMatch(account -> account.getRole() == AccountRole.PLATFORM_ADMIN));
        assertTrue(hasher.matches("synthetic-cofounder-password", captor.getAllValues().get(1).getPasswordHash()));
        when(repository.count()).thenReturn(2L);
        assertThrows(IllegalStateException.class, () -> service.provisionPlatformAdministrators(
                "other@example.test", "synthetic-owner-password", "another@example.test", "synthetic-cofounder-password"));
    }

    @Test
    void matchingFounderEmailsCannotCreateAnyAccounts() {
        assertThrows(IllegalStateException.class, () -> service.provisionPlatformAdministrators(
                "OWNER@example.test", "synthetic-owner-password", "owner@example.test", "synthetic-cofounder-password"));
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
