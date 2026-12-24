package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.PasswordHasher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:access-audit-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AccessAuditIntegrationTest {
    private static final String PASSWORD = "synthetic audit password";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;
    @MockitoSpyBean private com.MyChart.repositories.AccessEventRepository events;
    private Provider owner;
    private Provider other;
    private UUID patient;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"access_events", "invitations", "staff_assignments", "staff_memberships",
                "patient_provider_grants", "appointments", "encounters", "patients", "provider_time_off",
                "provider_availability", "provider_applications", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        owner = provider("owner@example.test");
        other = provider("other@example.test");
        patient = UUID.fromString(body(post("/api/v1/patients"), "owner@example.test", "PROVIDER",
                Map.of("givenName", "Synthetic", "familyName", "Patient", "dateOfBirth", "1990-01-01"), 201)
                .get("id").asText());
    }

    @Test
    void allowedAndDeniedAccessIsRecordedWithActorPatientAndResource() throws Exception {
        mvc.perform(get("/api/v1/patients/" + patient).with(user("owner@example.test").roles("PROVIDER")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/patients/" + patient).with(user("other@example.test").roles("PROVIDER")))
                .andExpect(status().isForbidden());
        String encounter = body(post("/api/v1/patients/" + patient + "/encounters"), "owner@example.test", "PROVIDER",
                Map.of("encounterAt", Instant.now().toString(), "visitType", "Synthetic visit", "status", "COMPLETED"),
                201).get("id").asText();

        assertEquals(1, count("PATIENT_CREATE", "ALLOWED", "owner@example.test"));
        assertEquals(1, count("PATIENT_VIEW", "ALLOWED", "owner@example.test"));
        assertEquals(1, count("PATIENT_VIEW", "DENIED", "other@example.test"));
        assertEquals(owner.getAccount().getId(), jdbc.queryForObject(
                "SELECT actor_account_id FROM access_events WHERE action = 'PATIENT_VIEW' AND outcome = 'ALLOWED'",
                UUID.class));
        assertEquals("PROVIDER", jdbc.queryForObject(
                "SELECT actor_role FROM access_events WHERE action = 'PATIENT_VIEW' AND outcome = 'DENIED'",
                String.class));
        assertEquals(UUID.fromString(encounter), jdbc.queryForObject(
                "SELECT resource_id FROM access_events WHERE action = 'ENCOUNTER_CREATE' AND patient_id = ?",
                UUID.class, patient));
    }

    @Test
    void sharingChangesAreRecorded() throws Exception {
        String grant = "/api/v1/access/patients/" + patient + "/providers/" + other.getId();
        mvc.perform(put(grant).with(user("other@example.test").roles("PROVIDER")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(put(grant).with(user("owner@example.test").roles("PROVIDER")).with(csrf()))
                .andExpect(status().isNoContent());
        assertEquals(1, count("SHARE_GRANT", "DENIED", "other@example.test"));
        assertEquals(1, count("SHARE_GRANT", "ALLOWED", "owner@example.test"));
        assertEquals(other.getId(), jdbc.queryForObject(
                "SELECT resource_id FROM access_events WHERE action = 'SHARE_GRANT' AND outcome = 'ALLOWED'",
                UUID.class));
    }

    @Test
    void auditFailureRollsBackTheClinicalWrite() {
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("Synthetic audit failure"))
                .when(events).save(any(com.MyChart.models.AccessEvent.class));
        assertThrows(jakarta.servlet.ServletException.class, () -> body(
                post("/api/v1/patients/" + patient + "/encounters"), "owner@example.test", "PROVIDER",
                Map.of("encounterAt", Instant.now().toString(), "visitType", "Must roll back", "status", "COMPLETED"), 201));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM encounters WHERE patient_id = ?", Integer.class, patient));
        assertEquals(0, count("ENCOUNTER_CREATE", "ALLOWED", "owner@example.test"));
    }

    @Test
    void onlyThePatientAndOwningProviderCanReadTheLogAndReadingItIsNotLogged() throws Exception {
        Account patientAccount = accounts.saveAndFlush(
                new Account("patient@example.test", hasher.hash(PASSWORD), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = ?", patientAccount.getId(), patient);
        mvc.perform(get("/api/v1/patients/" + patient).with(user("other@example.test").roles("PROVIDER")))
                .andExpect(status().isForbidden());
        String log = "/api/v1/patients/" + patient + "/access-log";

        mvc.perform(get(log).with(user("patient@example.test").roles("PATIENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].action").value("PATIENT_VIEW"))
                .andExpect(jsonPath("$.content[0].outcome").value("DENIED"))
                .andExpect(jsonPath("$.content[0].actorEmail").value("other@example.test"))
                .andExpect(jsonPath("$.content[0].clientIp").doesNotExist());
        mvc.perform(get(log).with(user("owner@example.test").roles("PROVIDER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));
        // A provider the record was shared with still may not read the log.
        mvc.perform(put("/api/v1/access/patients/" + patient + "/providers/" + other.getId())
                .with(user("owner@example.test").roles("PROVIDER")).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(log).with(user("other@example.test").roles("PROVIDER"))).andExpect(status().isForbidden());
        accounts.saveAndFlush(new Account("admin@example.test", hasher.hash(PASSWORD), AccountRole.PLATFORM_ADMIN));
        mvc.perform(get(log).with(user("admin@example.test").roles("PLATFORM_ADMIN"))).andExpect(status().isForbidden());

        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM access_events WHERE actor_email = 'patient@example.test'", Integer.class));
    }

    private int count(String action, String outcome, String actor) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM access_events WHERE action = ? AND outcome = ? AND actor_email = ?",
                Integer.class, action, outcome, actor);
    }

    private Provider provider(String email) {
        Account account = accounts.saveAndFlush(new Account(email, hasher.hash(PASSWORD), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName(email);
        provider.setAccount(account);
        return providers.saveAndFlush(provider);
    }

    private JsonNode body(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                          String email, String role, Object content, int code) throws Exception {
        String response = mvc.perform(request.with(user(email).roles(role)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(content)))
                .andExpect(status().is(code)).andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }
}
