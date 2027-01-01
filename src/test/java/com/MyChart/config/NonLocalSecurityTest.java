package com.MyChart.config;

import com.MyChart.controllers.AuthenticationController;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.services.AccountService;
import com.MyChart.utils.PasswordHasher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AuthenticationController.class)
@Import({SecurityConfig.class, AccountService.class, PasswordHasher.class, com.MyChart.sessions.SessionDirectory.class})
@ActiveProfiles("dev")
class NonLocalSecurityTest {

    @Autowired
    private MockMvc mvc;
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

    @Test
    void nonLocalProfileDoesNotExposeLoginOrClinicalEndpoints() throws Exception {
        mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").with(csrf())
                        .param("email", "synthetic@example.test").param("password", "synthetic password"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/patients").with(user("synthetic").roles("PLATFORM_ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }
}
