package com.MyChart.twostep;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:two-step-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false",
        "mychart.two-step.required-roles=PROVIDER"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class TwoStepIntegrationTest {
    private static final String PATIENT = "patient@example.test", DOCTOR = "doctor@example.test";
    private static final String PASSWORD = "synthetic two-step password";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;

    @BeforeEach
    void setUp() {
        for (String table : new String[] {"two_step_recovery_codes", "account_two_step", "access_events",
                "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        accounts.saveAndFlush(new Account(PATIENT, hasher.hash(PASSWORD), AccountRole.PATIENT));
        Provider doctor = new Provider();
        doctor.setDisplayName("Dr. Synthetic");
        doctor.setAccount(accounts.saveAndFlush(new Account(DOCTOR, hasher.hash(PASSWORD), AccountRole.PROVIDER)));
        providers.saveAndFlush(doctor);
    }

    @Test
    void aPatientTurnsItOnAndThenNeedsTheCodeEveryTime() throws Exception {
        MockHttpSession session = login(PATIENT);
        roles(session, "ROLE_PATIENT");
        mvc.perform(get("/api/v1/auth/two-step").session(session))
                .andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.required").value(false));

        String secret = enable(session);
        mvc.perform(get("/api/v1/auth/two-step").session(session))
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.recoveryCodesLeft").value(10));
        String stored = jdbc.queryForObject("SELECT secret_ciphertext FROM account_two_step", String.class);
        assertFalse(stored.contains(secret), "the secret is stored encrypted");
        mvc.perform(post("/api/v1/auth/two-step/setup").session(session).with(csrf())).andExpect(status().isConflict());
        logout(session);

        session = login(PATIENT);
        roles(session, "ROLE_TWO_STEP_PENDING");
        // Between the password and the code, nothing else opens.
        mvc.perform(get("/api/v1/patients").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/messages").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/two-step").session(session)).andExpect(status().isForbidden());
        code(session, "000000").andExpect(status().isBadRequest());
        String before = com.MyChart.support.MockSessionCookies.cookieOf(session);
        org.junit.jupiter.api.Assertions.assertNotNull(before, "signed in with a session cookie");
        String used = Totp.code(secret, Totp.step(Instant.now()) + 1);
        code(session, used).andExpect(status().isNoContent());
        assertNotEquals(before, com.MyChart.support.MockSessionCookies.cookieOf(session), "the session id changes once both steps pass");
        roles(session, "ROLE_PATIENT");
        // The same code cannot be used twice.
        logout(session);
        session = login(PATIENT);
        code(session, used).andExpect(status().isBadRequest());
    }

    @Test
    void recoveryCodesWorkOnceAndWrongCodesLockTheAccount() throws Exception {
        MockHttpSession session = login(PATIENT);
        String secret = enable(session);
        String recovery = lastRecoveryCodes[3];
        logout(session);

        session = login(PATIENT);
        code(session, recovery.toUpperCase()).andExpect(status().isNoContent());
        roles(session, "ROLE_PATIENT");
        mvc.perform(get("/api/v1/auth/two-step").session(session)).andExpect(jsonPath("$.recoveryCodesLeft").value(9));
        logout(session);
        session = login(PATIENT);
        code(session, recovery).andExpect(status().isBadRequest());
        for (int i = 0; i < 3; i++) code(session, "111111").andExpect(status().isBadRequest());
        code(session, "222222").andExpect(status().isTooManyRequests());
        // Locked: even the right password and code no longer work for now.
        mvc.perform(post("/api/v1/auth/login").param("email", PATIENT).param("password", PASSWORD).with(csrf()))
                .andExpect(status().isTooManyRequests());
        assertNotNull(secret);
    }

    @Test
    void aRequiredRoleMustSetItUpBeforeUsingTheAppAndCannotTurnItOff() throws Exception {
        MockHttpSession session = login(DOCTOR);
        roles(session, "ROLE_TWO_STEP_SETUP");
        mvc.perform(get("/api/v1/patients").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/two-step").session(session)).andExpect(jsonPath("$.required").value(true));
        enable(session);
        roles(session, "ROLE_PROVIDER");
        mvc.perform(get("/api/v1/patients").session(session)).andExpect(status().isOk());
        send(session, "/api/v1/auth/two-step/disable", Map.of("password", PASSWORD)).andExpect(status().isBadRequest());
    }

    @Test
    void aPatientCanTurnItOffWithTheirPasswordAndReplaceRecoveryCodes() throws Exception {
        MockHttpSession session = login(PATIENT);
        String secret = enable(session);
        String oldCode = lastRecoveryCodes[0];
        send(session, "/api/v1/auth/two-step/recovery-codes", Map.of("code", "000000")).andExpect(status().isBadRequest());
        JsonNode fresh = json(send(session, "/api/v1/auth/two-step/recovery-codes",
                Map.of("code", Totp.code(secret, Totp.step(Instant.now()) + 1))).andExpect(status().isOk()));
        assertEquals(10, fresh.get("recoveryCodes").size());
        assertNotEquals(oldCode, fresh.get("recoveryCodes").get(0).asString());
        send(session, "/api/v1/auth/two-step/disable", Map.of("password", "not the password")).andExpect(status().isBadRequest());
        send(session, "/api/v1/auth/two-step/disable", Map.of("password", PASSWORD)).andExpect(status().isNoContent());
        logout(session);
        roles(login(PATIENT), "ROLE_PATIENT");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM two_step_recovery_codes", Integer.class));
    }

    private String[] lastRecoveryCodes;

    private String enable(MockHttpSession session) throws Exception {
        JsonNode setup = json(mvc.perform(post("/api/v1/auth/two-step/setup").session(session).with(csrf()))
                .andExpect(status().isOk()));
        String secret = setup.get("secret").asString();
        assertTrue(setup.get("uri").asString().startsWith("otpauth://totp/MyChart%20Ethiopia:"));
        JsonNode again = json(mvc.perform(post("/api/v1/auth/two-step/setup").session(session).with(csrf()))
                .andExpect(status().isOk()));
        assertEquals(secret, again.get("secret").asString(), "asking twice shows the same secret");
        send(session, "/api/v1/auth/two-step/enable", Map.of("code", "000000")).andExpect(status().isBadRequest());
        JsonNode enabled = json(send(session, "/api/v1/auth/two-step/enable",
                Map.of("code", Totp.code(secret, Totp.step(Instant.now())))).andExpect(status().isOk()));
        assertEquals(10, enabled.get("recoveryCodes").size());
        lastRecoveryCodes = new String[10];
        for (int i = 0; i < 10; i++) lastRecoveryCodes[i] = enabled.get("recoveryCodes").get(i).asString();
        assertTrue(lastRecoveryCodes[0].matches("[a-z2-9]{5}-[a-z2-9]{5}"));
        return secret;
    }

    private MockHttpSession login(String email) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/v1/auth/login").session(session).param("email", email).param("password", PASSWORD).with(csrf()))
                .andExpect(status().isNoContent());
        return session;
    }

    private void logout(MockHttpSession session) throws Exception {
        mvc.perform(post("/api/v1/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());
    }

    private void roles(MockHttpSession session, String role) throws Exception {
        mvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.roles.length()").value(1)).andExpect(jsonPath("$.roles[0]").value(role));
    }

    private ResultActions code(MockHttpSession session, String code) throws Exception {
        return send(session, "/api/v1/auth/two-step/verify", Map.of("code", code));
    }

    private ResultActions send(MockHttpSession session, String path, Map<String, String> body) throws Exception {
        return mvc.perform(post(path).session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
