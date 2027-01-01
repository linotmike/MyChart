package com.MyChart.testlab;

import com.MyChart.config.SyntheticClinicFactory;
import com.MyChart.models.AccessAction;
import com.MyChart.repositories.AccessEventRepository;
import com.MyChart.sessions.SessionDirectory;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:test-lab;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=founder@testlab.example.test", "MYCHART_BOOTSTRAP_PASSWORD=synthetic-founder-password",
        "MYCHART_BOOTSTRAP_COFOUNDER_EMAIL=cofounder@testlab.example.test",
        "MYCHART_BOOTSTRAP_COFOUNDER_PASSWORD=synthetic-cofounder-password",
        "mychart.frontend-url=https://staging.example.test",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "mychart.two-step.key=c3ludGhldGljLXR3by1zdGVwLWtleS0zMi1ieXRlcyE=",
        "mychart.payments.provider=sandbox", "mychart.sms.provider=log",
        "mychart.jobs.enabled=false", "mychart.test-lab.enabled=true", "mychart.test-lab.seed-on-start=true"
})
@ActiveProfiles("staging")
@AutoConfigureMockMvc
class TestLabIntegrationTest {
    private static final String ADMIN = "founder@testlab.example.test";
    private static final String BASE = "/api/v1/admin/test-lab";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestLabService lab;
    @Autowired SyntheticClinicFactory factory;
    @Autowired PasswordHasher hasher;
    @Autowired SessionDirectory sessions;
    @Autowired org.springframework.session.FindByIndexNameSessionRepository<? extends org.springframework.session.Session> sessionStore;
    @MockitoBean JavaMailSender mail;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean AccessEventRepository events;

    @Test
    void startupIsIdempotentAndAllSyntheticRolesFollowNormalPermissions() throws Exception {
        var clinic = currentClinic();
        assertTrue(clinic.generation() > 0);
        int patients = count("patients");
        asAdmin(() -> { assertEquals(clinic, lab.initialize()); return null; });
        assertEquals(patients, count("patients"));
        mvc.perform(get("/api/v1/auth/me").with(user(ADMIN).roles("PLATFORM_ADMIN")))
                .andExpect(jsonPath("$.testLabEnabled").value(true));
        var credentials = reveal(clinic.generation());
        assertEquals(4, credentials.accounts().size());
        String doctor = credentials.accounts().get(0).email();
        String staff = credentials.accounts().get(1).email();
        String patient = credentials.accounts().get(2).email();
        String desk = credentials.accounts().get(3).email();
        assertTrue(hasher.matches(credentials.password(),
                jdbc.queryForObject("SELECT password_hash FROM accounts WHERE email=?", String.class, doctor)));
        assertNotEquals(credentials.password(), jdbc.queryForObject(
                "SELECT password_ciphertext FROM test_lab_state", String.class));
        String chart = "/api/v1/patients/" + clinic.patientId();
        mvc.perform(get(chart + "/results").with(user(doctor).roles("PROVIDER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
        mvc.perform(get(chart + "/results").with(user(patient).roles("PATIENT")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get(chart + "/medications").with(user(staff).roles("STAFF")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get(chart + "/bills").with(user(desk).roles("STAFF")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get(chart + "/medications").with(user(desk).roles("STAFF"))).andExpect(status().isForbidden());
        mvc.perform(get(chart).with(user(ADMIN).roles("PLATFORM_ADMIN"))).andExpect(status().isForbidden());
    }

    @Test
    void endpointsRequireCompletedAdminAuthenticationAndCsrfAndNeverCacheCredentials() throws Exception {
        int generation = currentClinic().generation();
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        for (String role : List.of("PATIENT", "PROVIDER", "STAFF", "TWO_STEP_SETUP", "TWO_STEP_PENDING")) {
            mvc.perform(post(BASE + "/credentials").with(user(ADMIN).roles(role)).with(csrf())
                    .contentType("application/json").content("{\"generation\":" + generation + "}"))
                    .andExpect(status().isForbidden());
        }
        String disabled = "disabled-admin@testlab.example.test";
        jdbc.update("INSERT INTO accounts(id,email,password_hash,role,enabled) VALUES (?,?,?,?,?)",
                UUID.randomUUID(), disabled, hasher.hash("synthetic-disabled-password"), "PLATFORM_ADMIN", false);
        mvc.perform(get(BASE).with(user(disabled).roles("PLATFORM_ADMIN"))).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/credentials").with(user(disabled).roles("PLATFORM_ADMIN")).with(csrf())
                .contentType("application/json").content("{\"generation\":" + generation + "}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/reset").with(user(ADMIN).roles("PLATFORM_ADMIN"))
                .contentType("application/json")
                .content("{\"generation\":" + generation + ",\"confirmation\":\"RETIRE AND RECREATE\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE).with(user(ADMIN).roles("PLATFORM_ADMIN")))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.password").doesNotExist());
        mvc.perform(post(BASE + "/credentials").with(user(ADMIN).roles("PLATFORM_ADMIN")).with(csrf())
                .contentType("application/json").content("{\"generation\":" + generation + "}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        assertEquals(ADMIN, jdbc.queryForObject(
                "SELECT actor_email FROM access_events WHERE action='TEST_LAB_CREDENTIALS' ORDER BY occurred_at DESC LIMIT 1",
                String.class));
    }

    @Test
    void retirementPreservesHistoryAndUnrelatedClinicsAndEndsOnlyTrackedSessions() throws Exception {
        String suffix = UUID.randomUUID() + ".outside.example.test";
        var outside = asAdmin(() -> factory.create(new SyntheticClinicFactory.Specification(
                "doctor@" + suffix, "staff@" + suffix, "patient@" + suffix, "synthetic-outside-password",
                "Outside " + suffix.substring(0, 8), null, null)));
        var old = currentClinic();
        var oldCredentials = reveal(old.generation());
        var oldSession = session(oldCredentials.accounts().get(0).email());
        var founderSession = session(ADMIN);
        var outsideSession = session("doctor@" + suffix);
        int patients = count("patients");
        int bills = count("bills");
        var fresh = resetClinic(old.generation());
        assertEquals(old.generation() + 1, fresh.generation());
        assertNotEquals(old.patientId(), fresh.patientId());
        assertEquals(patients + 1, count("patients"));
        assertEquals(bills + 2, count("bills"));
        for (var account : oldCredentials.accounts()) assertFalse(enabled(account.email()));
        assertTrue(enabled(ADMIN));
        assertTrue(enabled("cofounder@testlab.example.test"));
        assertTrue(enabled("doctor@" + suffix));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM patients WHERE id=?", Integer.class, outside.patientId()));
        assertEquals("SUSPENDED", jdbc.queryForObject("SELECT status FROM facilities WHERE id=?", String.class, old.facilityId()));
        assertTrue(sessions.sessionsOf(oldCredentials.accounts().get(0).email(), oldSession).isEmpty());
        assertFalse(sessions.sessionsOf(ADMIN, founderSession).isEmpty());
        assertFalse(sessions.sessionsOf("doctor@" + suffix, outsideSession).isEmpty());
        assertEquals(ADMIN, jdbc.queryForObject(
                "SELECT actor_email FROM access_events WHERE action='TEST_LAB_RESET' ORDER BY occurred_at DESC LIMIT 1",
                String.class));
        var freshCredentials = reveal(fresh.generation());
        assertNotEquals(oldCredentials.password(), freshCredentials.password());
        mvc.perform(get("/api/v1/patients/" + old.patientId() + "/medications")
                .with(user(freshCredentials.accounts().get(0).email()).roles("PROVIDER"))).andExpect(status().isForbidden());
    }

    @Test
    void staleTabsAndMissingConfirmationCannotRetireTheNewClinic() throws Exception {
        var old = currentClinic();
        mvc.perform(post(BASE + "/reset").with(user(ADMIN).roles("PLATFORM_ADMIN")).with(csrf())
                .contentType("application/json").content("{\"generation\":" + old.generation() + ",\"confirmation\":\"yes\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(old, currentClinic());
        var fresh = resetClinic(old.generation());
        mvc.perform(post(BASE + "/reset").with(user(ADMIN).roles("PLATFORM_ADMIN")).with(csrf())
                .contentType("application/json").content("{\"generation\":" + old.generation()
                        + ",\"confirmation\":\"RETIRE AND RECREATE\"}")).andExpect(status().isConflict());
        mvc.perform(post(BASE + "/credentials").with(user(ADMIN).roles("PLATFORM_ADMIN")).with(csrf())
                .contentType("application/json").content("{\"generation\":" + old.generation() + "}"))
                .andExpect(status().isConflict());
        assertEquals(fresh.patientId(), currentClinic().patientId());
        assertEquals(fresh.generation(), currentClinic().generation());
    }

    @Test
    void failedRequiredAuditRollsBackRetirementAndDoesNotEndSessions() throws Exception {
        var old = currentClinic();
        var login = reveal(old.generation()).accounts().get(0).email();
        var request = session(login);
        int patients = count("patients");
        doThrow(new IllegalStateException("Synthetic required audit failure")).when(events).save(
                org.mockito.ArgumentMatchers.argThat(event -> event != null && event.getAction() == AccessAction.TEST_LAB_RESET));
        try {
            assertThrows(IllegalStateException.class, () -> asAdmin(() -> lab.reset(old.generation(), "RETIRE AND RECREATE")));
        } finally { reset(events); }
        assertEquals(old, currentClinic());
        assertEquals(patients, count("patients"));
        assertTrue(enabled(login));
        assertFalse(sessions.sessionsOf(login, request).isEmpty());
    }

    @Test
    void concurrentResetsCreateOnlyOneNewGeneration() throws Exception {
        var old = currentClinic();
        int patients = count("patients");
        var start = new java.util.concurrent.CountDownLatch(1);
        int completed = 0;
        int stale = 0;
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<TestLabService.Summary> work = () -> {
                start.await();
                return asAdmin(() -> lab.reset(old.generation(), "RETIRE AND RECREATE"));
            };
            var first = executor.submit(work);
            var second = executor.submit(work);
            start.countDown();
            for (var future : List.of(first, second)) {
                try {
                    assertEquals(old.generation() + 1, future.get(30, java.util.concurrent.TimeUnit.SECONDS).generation());
                    completed++;
                } catch (java.util.concurrent.ExecutionException failure) {
                    assertInstanceOf(com.MyChart.exceptions.ConflictException.class, failure.getCause());
                    stale++;
                }
            }
        }
        assertEquals(1, completed);
        assertEquals(1, stale);
        assertEquals(old.generation() + 1, currentClinic().generation());
        assertEquals(patients + 1, count("patients"));
    }

    private TestLabService.Summary currentClinic() throws Exception {
        return mapper.readValue(mvc.perform(get(BASE).with(user(ADMIN).roles("PLATFORM_ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), TestLabService.Summary.class);
    }

    private TestLabService.Credentials reveal(int generation) throws Exception {
        return mapper.readValue(mvc.perform(post(BASE + "/credentials").with(user(ADMIN).roles("PLATFORM_ADMIN")).with(csrf())
                .contentType("application/json").content("{\"generation\":" + generation + "}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), TestLabService.Credentials.class);
    }

    private TestLabService.Summary resetClinic(int generation) throws Exception {
        return mapper.readValue(mvc.perform(post(BASE + "/reset").with(user(ADMIN).roles("PLATFORM_ADMIN")).with(csrf())
                .contentType("application/json").content("{\"generation\":" + generation
                        + ",\"confirmation\":\"RETIRE AND RECREATE\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), TestLabService.Summary.class);
    }

    private boolean enabled(String email) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT enabled FROM accounts WHERE email=?", Boolean.class, email));
    }
    private int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class); }
    /** A signed-in session of this account in the shared session store, as another server would have made it. */
    private MockHttpServletRequest session(String email) {
        org.springframework.session.Session stored = sessionStore.createSession();
        stored.setAttribute(org.springframework.session.FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, email);
        stored.setAttribute(SessionDirectory.HANDLE, "handle-" + java.util.UUID.randomUUID());
        stored.setAttribute(SessionDirectory.EMAIL, email);
        stored.setAttribute(SessionDirectory.SIGNED_IN_AT, java.time.Instant.now());
        stored.setAttribute(SessionDirectory.DEVICE, "Synthetic device");
        stored.setAttribute(SessionDirectory.IP_ADDRESS, "127.0.0.1");
        save(stored);
        return new MockHttpServletRequest();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void save(org.springframework.session.Session stored) {
        ((org.springframework.session.SessionRepository) sessionStore).save(stored);
    }
    private <T> T asAdmin(java.util.function.Supplier<T> work) {
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(ADMIN, null,
                List.of(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN"))));
        SecurityContextHolder.setContext(context);
        try { return work.get(); } finally { SecurityContextHolder.setContext(previous); }
    }
}
