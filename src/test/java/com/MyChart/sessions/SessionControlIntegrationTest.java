package com.MyChart.sessions;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.PasswordResetToken;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.PasswordResetTokenRepository;
import com.MyChart.utils.InvitationTokens;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** People see where they are signed in and can end those sessions; resets and disabled accounts end them all. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:session-control-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false",
        "mychart.sessions.recheck-seconds=0"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class SessionControlIntegrationTest {
    private static final String PASSWORD = "synthetic-password-1";
    private static final String WINDOWS = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36";
    private static final String IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private PasswordResetTokenRepository resetTokens;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;
    @Autowired private org.springframework.session.FindByIndexNameSessionRepository<? extends org.springframework.session.Session> store;

    @BeforeEach
    void setUp() {
        for (String table : new String[] {"password_reset_tokens", "login_attempts", "accounts"}) {
            try {
                jdbc.update("DELETE FROM " + table);
            } catch (Exception missing) {
                // Not every table exists in every schema version.
            }
        }
        accounts.saveAndFlush(new Account("abebe@example.test", hasher.hash(PASSWORD), AccountRole.PATIENT, true));
        accounts.saveAndFlush(new Account("chaltu@example.test", hasher.hash(PASSWORD), AccountRole.PATIENT, true));
    }

    @Test
    void peopleSeeWhereTheyAreSignedInAndEndOtherSessions() throws Exception {
        MockHttpSession laptop = signIn("abebe@example.test", WINDOWS);
        MockHttpSession phone = signIn("abebe@example.test", IPHONE);
        MockHttpSession other = signIn("chaltu@example.test", WINDOWS);

        JsonNode sessions = list(laptop);
        assertEquals(2, sessions.size());
        String phoneId = null, laptopId = null;
        for (JsonNode s : sessions) {
            if (s.path("current").asBoolean()) { laptopId = s.path("id").asString(); assertEquals("Chrome on Windows", s.path("device").asString()); }
            else { phoneId = s.path("id").asString(); assertEquals("Safari on iPhone", s.path("device").asString()); }
        }
        assertTrue(laptopId != null && phoneId != null);
        for (JsonNode s : sessions) {
            assertFalse(s.path("id").asString().equals(laptop.getId()) || s.path("id").asString().equals(phone.getId()),
                    "servlet session ids are never shown");
            assertTrue(s.path("id").asString().length() >= 20, "handles are long random values");
        }

        // Someone else cannot end it; the current session is ended by signing out, not here.
        mvc.perform(delete("/api/v1/auth/sessions/" + phoneId).session(other).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/auth/sessions/" + laptopId).session(laptop).with(csrf())).andExpect(status().isNotFound());

        mvc.perform(delete("/api/v1/auth/sessions/" + phoneId).session(laptop).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/auth/me").session(phone)).andExpect(status().isUnauthorized());
        assertEquals(1, list(laptop).size());

        // Signing out everywhere else keeps only this one.
        MockHttpSession tablet = signIn("abebe@example.test", IPHONE);
        mvc.perform(post("/api/v1/auth/sessions/end-others").session(laptop).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ended").value(1));
        mvc.perform(get("/api/v1/auth/me").session(tablet)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(laptop)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").session(other)).andExpect(status().isOk());
    }

    @Test
    void aPasswordResetEndsEverySessionOfThatAccount() throws Exception {
        MockHttpSession laptop = signIn("abebe@example.test", WINDOWS);
        MockHttpSession other = signIn("chaltu@example.test", WINDOWS);
        String token = InvitationTokens.generate();
        Account abebe = accounts.findByEmail("abebe@example.test").orElseThrow();
        resetTokens.saveAndFlush(new PasswordResetToken(abebe, InvitationTokens.hash(token), Instant.now(),
                Instant.now().plus(1, ChronoUnit.HOURS)));

        mvc.perform(post("/api/v1/auth/password-reset/confirm").with(csrf()).contentType("application/json")
                        .content("{\"token\":\"" + token + "\",\"password\":\"a-new-synthetic-password\"}"))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(get("/api/v1/auth/me").session(laptop)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(other)).andExpect(status().isOk());
    }

    @Test
    void aDisabledAccountIsSignedOutOnItsNextRequest() throws Exception {
        MockHttpSession laptop = signIn("abebe@example.test", WINDOWS);
        jdbc.update("UPDATE accounts SET enabled = false WHERE email = 'abebe@example.test'");
        mvc.perform(get("/api/v1/auth/me").session(laptop)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(laptop)).andExpect(status().isUnauthorized());
    }

    @Test
    void aDeviceThatHasOnlySignedInIsListedAndSignedOutToo() throws Exception {
        MockHttpSession laptop = signIn("abebe@example.test", WINDOWS);
        // The directory is shared by every test in this context, so count from here.
        int before = list(laptop).size();
        // Signs in and makes no other request yet.
        MockHttpSession phone = new MockHttpSession();
        mvc.perform(post("/api/v1/auth/login").session(phone).with(csrf()).header("User-Agent", IPHONE)
                        .param("email", "abebe@example.test").param("password", PASSWORD))
                .andExpect(status().isNoContent());
        assertEquals(before + 1, list(laptop).size());
        mvc.perform(post("/api/v1/auth/sessions/end-others").session(laptop).with(csrf())).andExpect(status().is2xxSuccessful());
        mvc.perform(get("/api/v1/auth/me").session(phone)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(laptop)).andExpect(status().isOk());
    }

    @Test
    void aRequestThatStartedBeforeSigningInCannotUndoTheSignIn() throws Exception {
        // The browser has a session before signing in (it holds the CSRF token).
        MockHttpSession browser = new MockHttpSession();
        mvc.perform(get("/api/v1/auth/csrf").session(browser)).andExpect(status().isOk());
        String before = sessionId(browser);
        assertTrue(before != null, "the CSRF request starts a session");
        // Another request from the same browser is still running, with the copy it loaded before the sign-in.
        org.springframework.session.Session stale = store.findById(before);
        stale.setLastAccessedTime(Instant.now());
        Thread.sleep(20);
        mvc.perform(post("/api/v1/auth/login").session(browser).with(csrf()).header("User-Agent", WINDOWS)
                        .param("email", "abebe@example.test").param("password", PASSWORD))
                .andExpect(status().isNoContent());
        assertFalse(before.equals(sessionId(browser)), "signing in gives the session a new id");
        // Now that older request finishes and its copy is written back.
        saveInStore(stale);
        mvc.perform(get("/api/v1/auth/me").session(browser)).andExpect(status().isOk());
        assertEquals(1, list(browser).size());
    }

    private static String sessionId(MockHttpSession browser) {
        String cookie = com.MyChart.support.MockSessionCookies.cookieOf(browser);
        return cookie == null ? null : new String(java.util.Base64.getDecoder().decode(cookie), java.nio.charset.StandardCharsets.UTF_8);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void saveInStore(org.springframework.session.Session session) {
        ((org.springframework.session.SessionRepository) store).save(session);
    }

    @Test
    void theSessionCookieIsJsessionidHttpOnlyAndSameSiteStrict() throws Exception {
        String cookie = mvc.perform(post("/api/v1/auth/login").with(csrf()).header("User-Agent", WINDOWS)
                        .param("email", "abebe@example.test").param("password", PASSWORD))
                .andExpect(status().isNoContent()).andReturn().getResponse().getHeader("Set-Cookie");
        assertTrue(cookie != null && cookie.startsWith("JSESSIONID="), cookie);
        assertTrue(cookie.contains("HttpOnly") && cookie.contains("SameSite=Strict") && cookie.contains("Path=/"), cookie);
        // The local profile used by this test is plain HTTP on this computer, so it alone leaves out Secure.
    }

    /** Signs in with the form (which registers the session), then makes a first signed-in request. */
    private MockHttpSession signIn(String email, String userAgent) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/v1/auth/login").session(session).with(csrf()).header("User-Agent", userAgent)
                        .param("email", email).param("password", PASSWORD))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/auth/me").session(session).header("User-Agent", userAgent)).andExpect(status().isOk());
        return session;
    }

    private JsonNode list(MockHttpSession session) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/auth/sessions").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
}
