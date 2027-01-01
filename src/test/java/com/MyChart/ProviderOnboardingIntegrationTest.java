package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.ProviderApplicationStatus;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderApplicationRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.services.ProviderApplicationService;
import com.MyChart.services.AccountService;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:provider-onboarding-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.yaml",
        "MYCHART_BOOTSTRAP_EMAIL=",
        "MYCHART_BOOTSTRAP_PASSWORD="
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ProviderOnboardingIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private ProviderApplicationRepository applications;
    @Autowired
    private ProviderRepository providers;
    @Autowired
    private ProviderApplicationService service;
    @Autowired
    private AccountService accountService;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        applications.deleteAll();
        providers.deleteAll();
        accounts.deleteAll();
        accounts.saveAndFlush(new Account(
                "admin@example.test", hasher.hash("synthetic password"), AccountRole.PLATFORM_ADMIN));
    }

    @Test
    void applicationsCannotPreventInitialAdministratorProvisioning() throws Exception {
        accounts.deleteAll();
        mvc.perform(post("/api/v1/onboarding/provider-applications").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(applicationJson("first-applicant@example.test", "Provider")))
                .andExpect(status().isConflict());
        assertEquals(0L, accounts.count());
        accountService.provisionPlatformAdministrator("admin@example.test", "synthetic password");
        assertTrue(accounts.existsByRoleAndEnabledTrue(AccountRole.PLATFORM_ADMIN));
    }

    @Test
    void approvalEnablesLoginAndLinksOnlyTheApplicantsProvider() throws Exception {
        JsonNode application = apply("PROVIDER@example.test", " Synthetic Provider ");
        UUID id = UUID.fromString(application.get("id").asString());
        assertEquals("PENDING", application.get("status").asString());
        assertFalse(accounts.findByEmail("provider@example.test").orElseThrow().isEnabled());
        login("provider@example.test", 401);
        // A disabled account's session is ended rather than only refused.
        mvc.perform(get("/api/v1/onboarding/provider-applications")
                        .with(user("provider@example.test").roles("PROVIDER")))
                .andExpect(status().isUnauthorized());
        MockHttpSession admin = login("admin@example.test", 204);
        mvc.perform(get("/api/v1/onboarding/provider-applications").session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist());
        mvc.perform(post("/api/v1/onboarding/provider-applications/{id}/approve", id).session(admin))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/onboarding/provider-applications/{id}/approve", id)
                        .session(admin).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.reviewedBy").value("admin@example.test"))
                .andExpect(jsonPath("$.reviewedAt").isNotEmpty());
        assertTrue(accounts.findByEmail("provider@example.test").orElseThrow().isEnabled());
        var provider = providers.findByAccount_Email("provider@example.test").orElseThrow();
        assertEquals("Synthetic Provider", provider.getDisplayName());
        MockHttpSession applicant = login("provider@example.test", 204);
        mvc.perform(get("/api/v1/onboarding/provider").session(applicant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(provider.getId().toString()));
        mvc.perform(get("/api/v1/patients").session(applicant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(post("/api/v1/onboarding/provider-applications/{id}/approve", id)
                        .session(admin).with(csrf())).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/onboarding/provider-applications/{id}/deny", id)
                        .session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Too late\"}")).andExpect(status().isConflict());
        assertEquals(1L, providers.count());
        mvc.perform(get("/api/v1/onboarding/provider-applications").param("size", "101").session(admin))
                .andExpect(status().isBadRequest());
    }

    @Test
    void denialIsAuditedAndCannotEnableLoginOrLaterBeApproved() throws Exception {
        String id = apply("denied@example.test", "Denied Provider").get("id").asString();
        MockHttpSession admin = login("admin@example.test", 204);
        mvc.perform(post("/api/v1/onboarding/provider-applications/{id}/deny", id)
                        .session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\" \"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/onboarding/provider-applications/{id}/deny", id)
                        .session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\" Synthetic review failed \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DENIED"))
                .andExpect(jsonPath("$.denialReason").value("Synthetic review failed"));
        login("denied@example.test", 401);
        assertFalse(accounts.findByEmail("denied@example.test").orElseThrow().isEnabled());
        assertEquals(0L, providers.count());
        mvc.perform(post("/api/v1/onboarding/provider-applications/{id}/approve", id)
                        .session(admin).with(csrf())).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/onboarding/provider-applications").param("status", "DENIED").session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void invalidOrDuplicateApplicationsDoNotCreateExtraAccountsOrPermitPrivilegeEscalation() throws Exception {
        mvc.perform(post("/api/v1/onboarding/provider-applications")
                        .contentType(MediaType.APPLICATION_JSON).content(applicationJson("missing@example.test", "Provider")))
                .andExpect(status().isForbidden());
        String overlong = mapper.writeValueAsString(new com.MyChart.dto.ApplyProviderRequest(
                "invalid@example.test", "\u00e9".repeat(37), "Provider"));
        mvc.perform(post("/api/v1/onboarding/provider-applications").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(overlong))
                .andExpect(status().isBadRequest());
        apply("duplicate@example.test", "Provider");
        mvc.perform(post("/api/v1/onboarding/provider-applications").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(applicationJson("DUPLICATE@example.test", "Provider")))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/onboarding/provider-applications").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(applicationJson("another@example.test", " ")))
                .andExpect(status().isBadRequest());
        assertEquals(2L, accounts.count());
        assertEquals(1L, applications.count());
        assertEquals(AccountRole.PROVIDER, accounts.findByEmail("duplicate@example.test").orElseThrow().getRole());
        assertFalse(accounts.findByEmail("duplicate@example.test").orElseThrow().isEnabled());
        String id = applications.findAll().get(0).getId().toString();
        for (String role : new String[]{"PROVIDER", "STAFF", "PATIENT"}) {
            mvc.perform(post("/api/v1/onboarding/provider-applications/{id}/approve", id)
                            .with(user("duplicate@example.test").roles(role)).with(csrf()))
                    // Disabled until approved: the session is ended, so nothing it asks for goes through.
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    @WithMockUser(username = "provider@example.test", roles = "PROVIDER")
    void serviceCannotReturnAnotherProvidersLinkOrAcceptASpoofedReviewer() {
        assertThrows(AccessDeniedException.class, () -> service.currentProvider("unrelated@example.test"));
        assertThrows(AccessDeniedException.class, () -> service.approve(UUID.randomUUID(), "admin@example.test"));
    }

    @Test
    void failedApprovalRollsBackProviderCreationAndLeavesTheApplicantPending() throws Exception {
        UUID id = UUID.fromString(apply("rollback@example.test", "Rollback Provider").get("id").asString());
        MockHttpSession admin = login("admin@example.test", 204);
        jdbc.execute("ALTER TABLE accounts ADD CONSTRAINT test_block_enable CHECK (enabled = false OR role = 'PLATFORM_ADMIN')");
        try {
            assertThrows(ServletException.class, () -> mvc.perform(
                    post("/api/v1/onboarding/provider-applications/{id}/approve", id).session(admin).with(csrf())));
            assertFalse(accounts.findByEmail("rollback@example.test").orElseThrow().isEnabled());
            assertEquals(ProviderApplicationStatus.PENDING, applications.findById(id).orElseThrow().getStatus());
            assertEquals(0L, providers.count());
        } finally {
            jdbc.execute("ALTER TABLE accounts DROP CONSTRAINT test_block_enable");
        }
    }

    private JsonNode apply(String email, String name) throws Exception {
        var response = mvc.perform(post("/api/v1/onboarding/provider-applications").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(applicationJson(email, name)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsString());
    }

    private String applicationJson(String email, String name) throws Exception {
        var body = mapper.createObjectNode();
        body.put("email", email).put("password", "synthetic password").put("displayName", name)
                .put("role", "PLATFORM_ADMIN").put("enabled", true);
        return mapper.writeValueAsString(body);
    }

    private MockHttpSession login(String email, int expectedStatus) throws Exception {
        // The session cookie the server sets is carried by this mock session (see MockSessionCookies).
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/v1/auth/login").session(session).with(csrf())
                        .param("email", email).param("password", "synthetic password"))
                .andExpect(status().is(expectedStatus));
        return session;
    }
}
