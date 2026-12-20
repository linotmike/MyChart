package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.utils.PasswordHasher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:account-security-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AccountSecurityIntegrationTest {
    private static final String PASSWORD = "synthetic security password";
    private static final Pattern RESET_LINK = Pattern.compile("#reset=([A-Za-z0-9_-]{43})");
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;

    @BeforeEach
    void setUp() {
        for (String table : new String[] {"password_reset_tokens", "refill_requests", "medications", "conditions",
                "allergies", "provider_facility_affiliations", "facilities", "access_events", "invitations",
                "staff_assignments", "staff_memberships", "patient_provider_grants", "appointments", "encounters",
                "patients", "provider_time_off", "provider_availability", "provider_applications", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        reset(mail);
    }

    @Test
    void fiveWrongPasswordsLockTheAccountEvenAgainstTheRightPassword() throws Exception {
        account("locked@example.test");
        for (int i = 0; i < 5; i++) login("locked@example.test", "wrong password " + i).andExpect(status().isUnauthorized());
        login("locked@example.test", PASSWORD).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "900"));
    }

    @Test
    void aSuccessfulSignInResetsTheFailureCount() throws Exception {
        account("careful@example.test");
        for (int i = 0; i < 4; i++) login("careful@example.test", "wrong").andExpect(status().isUnauthorized());
        login("careful@example.test", PASSWORD).andExpect(status().isNoContent());
        for (int i = 0; i < 4; i++) login("careful@example.test", "wrong").andExpect(status().isUnauthorized());
        login("careful@example.test", PASSWORD).andExpect(status().isNoContent());
    }

    @Test
    void unknownEmailsAreThrottledTheSameWaySoAccountsCannotBeDiscovered() throws Exception {
        for (int i = 0; i < 5; i++) login("nobody@example.test", "wrong").andExpect(status().isUnauthorized());
        login("nobody@example.test", "wrong").andExpect(status().isTooManyRequests());
    }

    @Test
    void aResetLinkSetsANewPasswordOnceAndClearsTheLock() throws Exception {
        account("forgetful@example.test");
        for (int i = 0; i < 5; i++) login("forgetful@example.test", "wrong").andExpect(status().isUnauthorized());

        requestReset("FORGETFUL@example.test").andExpect(status().isAccepted());
        String token = lastResetToken();
        confirm(token, "short").andExpect(status().isBadRequest());
        confirm(token, "a brand new synthetic password").andExpect(status().isNoContent());
        confirm(token, "another new synthetic password").andExpect(status().isBadRequest());

        login("forgetful@example.test", PASSWORD).andExpect(status().isUnauthorized());
        login("forgetful@example.test", "a brand new synthetic password").andExpect(status().isNoContent());
    }

    @Test
    void requestsLookTheSameForUnknownEmailsAndAreLimitedPerHour() throws Exception {
        requestReset("ghost@example.test").andExpect(status().isAccepted());
        verify(mail, never()).send(any(SimpleMailMessage.class));

        account("busy@example.test");
        for (int i = 0; i < 4; i++) requestReset("busy@example.test").andExpect(status().isAccepted());
        verify(mail, times(3)).send(any(SimpleMailMessage.class));
    }

    @Test
    void expiredAndEarlierLinksStopWorking() throws Exception {
        account("twice@example.test");
        requestReset("twice@example.test");
        String first = lastResetToken();
        requestReset("twice@example.test");
        String second = lastResetToken();
        confirm(second, "a brand new synthetic password").andExpect(status().isNoContent());
        confirm(first, "an older link synthetic password").andExpect(status().isBadRequest());

        requestReset("twice@example.test");
        String third = lastResetToken();
        jdbc.update("UPDATE password_reset_tokens SET expires_at = created_at WHERE used_at IS NULL");
        confirm(third, "an expired link synthetic password").andExpect(status().isBadRequest());
    }

    @Test
    void pendingApplicantsCannotResetTheirWayIn() throws Exception {
        Account pending = new Account("pending@example.test", hasher.hash(PASSWORD), AccountRole.PROVIDER, false);
        accounts.saveAndFlush(pending);
        requestReset("pending@example.test").andExpect(status().isAccepted());
        verify(mail, never()).send(any(SimpleMailMessage.class));
    }

    private void account(String email) {
        accounts.saveAndFlush(new Account(email, hasher.hash(PASSWORD), AccountRole.PATIENT));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").with(csrf()).param("email", email).param("password", password));
    }

    private ResultActions requestReset(String email) throws Exception {
        return mvc.perform(post("/api/v1/auth/password-reset/request").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("email", email))));
    }

    private ResultActions confirm(String token, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/password-reset/confirm").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("token", token, "password", password))));
    }

    private String lastResetToken() {
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeastOnce()).send(sent.capture());
        Matcher match = RESET_LINK.matcher(sent.getAllValues().getLast().getText());
        assertTrue(match.find(), "reset link in email");
        return match.group(1);
    }
}
