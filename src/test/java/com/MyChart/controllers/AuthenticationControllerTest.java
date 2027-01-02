package com.MyChart.controllers;

import com.MyChart.config.SecurityConfig;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.services.AccountService;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AuthenticationController.class)
@Import({SecurityConfig.class, AccountService.class, PasswordHasher.class, com.MyChart.sessions.SessionDirectory.class})
@ActiveProfiles("local")
class AuthenticationControllerTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private PasswordHasher hasher;
    /** This slice has no database, so no session store; the session directory gets a stand-in. */
    @MockitoBean
    private org.springframework.session.FindByIndexNameSessionRepository<org.springframework.session.Session> sessionStore;

    @MockitoBean
    private com.MyChart.services.AccessLogService accessLog;
    @MockitoBean
    private com.MyChart.services.LoginAttemptService loginAttempts;
    @MockitoBean
    private com.MyChart.services.PasswordResetService passwordResets;
    @MockitoBean
    private AccountRepository repository;
    @MockitoBean
    private com.MyChart.twostep.TwoStepService twoStep;

    @BeforeEach
    void setUp() {
        when(repository.findByEmail("admin@example.test")).thenReturn(Optional.of(new Account(
                "admin@example.test", hasher.hash("synthetic password"), AccountRole.PLATFORM_ADMIN)));
    }

    @Test
    void loginRotatesSessionAndLogoutInvalidatesItUsingRealCsrfTokens() throws Exception {
        var csrfResult = mvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate"))
                .andReturn();
        MockHttpSession session = (MockHttpSession) csrfResult.getRequest().getSession(false);
        String previousId = session.getId();
        var token = mapper.readTree(csrfResult.getResponse().getContentAsString());
        // Like a browser, send the session cookie (Spring Framework 7.1's mock request no longer assumes one).
        var login = mvc.perform(post("/api/v1/auth/login").session(session)
                        .with(request -> { request.setRequestedSessionId(previousId); return request; })
                        .header(token.get("headerName").asString(), token.get("token").asString())
                        .param("email", "ADMIN@EXAMPLE.TEST").param("password", "synthetic password"))
                .andExpect(status().isNoContent()).andReturn();
        // Signing in starts a new session and ends the old one.
        assertTrue(session.isInvalid());
        session = (MockHttpSession) login.getRequest().getSession(false);
        assertNotEquals(previousId, session.getId());
        mvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("admin@example.test"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_PLATFORM_ADMIN"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(post("/api/v1/auth/logout").session(session)
                        .header(token.get("headerName").asString(), token.get("token").asString()))
                .andExpect(status().isForbidden());
        var refreshed = mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn();
        var logoutToken = mapper.readTree(refreshed.getResponse().getContentAsString());
        mvc.perform(post("/api/v1/auth/logout").session(session)
                        .header(logoutToken.get("headerName").asString(), logoutToken.get("token").asString()))
                .andExpect(status().isNoContent());
        assertTrue(session.isInvalid());
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsMissingCsrfAndUsesTheSameErrorForBadOrUnknownCredentials() throws Exception {
        mvc.perform(post("/api/v1/auth/login").param("email", "admin@example.test")
                        .param("password", "synthetic password"))
                .andExpect(status().isForbidden());
        for (String email : new String[]{"admin@example.test", "unknown@example.test"}) {
            mvc.perform(post("/api/v1/auth/login").with(csrf())
                            .param("email", email).param("password", "wrong password"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Invalid credentials"));
        }
    }

    @Test
    void platformAdminCannotReadClinicalDataAndThereIsNoUnrestrictedSignup() throws Exception {
        mvc.perform(get("/api/v1/patients")).andExpect(status().isUnauthorized());
        for (AccountRole role : AccountRole.values()) {
            mvc.perform(post("/api/v1/providers").with(user("synthetic").roles(role.name())).with(csrf()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/patients").with(user("synthetic").roles("PLATFORM_ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/register").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/logout").with(user("synthetic")))
                .andExpect(status().isForbidden());
    }
}
