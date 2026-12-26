package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.utils.PasswordHasher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sign-ins, sign-outs and administrative changes are in the access log, and administrators can search and export it. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:audit-hardening-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AuditHardeningIntegrationTest {
    private static final String PASSWORD = "synthetic-password-1";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;

    @BeforeEach
    void setUp() {
        for (String table : new String[] {"organization_members", "organizations", "access_events", "accounts"}) {
            try {
                jdbc.update("DELETE FROM " + table);
            } catch (Exception referenced) {
                // Rows other tests left behind that this test does not use.
            }
        }
        accounts.saveAndFlush(new Account("patient@example.test", hasher.hash(PASSWORD), AccountRole.PATIENT, true));
        accounts.saveAndFlush(new Account("admin@example.test", hasher.hash(PASSWORD), AccountRole.PLATFORM_ADMIN, true));
    }

    @Test
    void signInsAndSignOutsAreLoggedWithTheAccountTheyAreAbout() throws Exception {
        mvc.perform(post("/api/v1/auth/login").with(csrf()).param("email", "patient@example.test").param("password", "wrong-password-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").with(csrf()).param("email", "=Nobody@Example.test").param("password", "wrong-password-1"))
                .andExpect(status().isUnauthorized());
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/v1/auth/login").session(session).with(csrf()).param("email", "patient@example.test").param("password", PASSWORD))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/sessions/end-others").session(session).with(csrf())).andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT action, outcome, actor_email, actor_account_id, patient_id FROM access_events ORDER BY occurred_at");
        assertEquals(List.of("SESSION_END_OTHERS/ALLOWED/patient@example.test", "SIGN_IN/ALLOWED/patient@example.test",
                        "SIGN_IN/DENIED/=nobody@example.test", "SIGN_IN/DENIED/patient@example.test",
                        "SIGN_OUT/ALLOWED/patient@example.test"),
                rows.stream().map(r -> r.get("ACTION") + "/" + r.get("OUTCOME") + "/" + r.get("ACTOR_EMAIL")).sorted().toList());
        for (Map<String, Object> r : rows) {
            if ("=nobody@example.test".equals(r.get("ACTOR_EMAIL"))) assertNull(r.get("ACTOR_ACCOUNT_ID"), "an unknown address has no account");
            else assertNotNull(r.get("ACTOR_ACCOUNT_ID"), "events about a real account name it");
        }
        rows.forEach(r -> assertNull(r.get("PATIENT_ID"), "security events are not about a patient record"));
    }

    @Test
    void administrativeChangesAreLoggedIncludingRefusedOnes() throws Exception {
        String body = mvc.perform(post("/api/v1/admin/organizations").with(user("admin@example.test").roles("PLATFORM_ADMIN")).with(csrf())
                        .contentType("application/json").content("{\"name\":\"Synthetic Health Group\",\"kind\":\"HEALTH_SYSTEM\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(body).get("id").asText();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = 'ORGANIZATION_CREATE' "
                + "AND outcome = 'ALLOWED' AND actor_email = 'admin@example.test' AND resource_id = ?", Integer.class,
                java.util.UUID.fromString(id)));

        // Someone without the right is refused at the door; the administrator's change is logged.
        mvc.perform(post("/api/v1/admin/organizations/" + id + "/suspend").with(user("patient@example.test").roles("PATIENT")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/organizations/" + id + "/suspend").with(user("admin@example.test").roles("PLATFORM_ADMIN")).with(csrf()))
                .andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = 'ORGANIZATION_STATUS_UPDATE' "
                + "AND outcome = 'ALLOWED'", Integer.class));
    }

    @Test
    void administratorsSearchAndExportTheLogAndThatIsLoggedToo() throws Exception {
        mvc.perform(post("/api/v1/auth/login").with(csrf()).param("email", "=cmd|calc@example.test").param("password", "wrong-password-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").with(csrf()).param("email", "patient@example.test").param("password", "wrong-password-1"))
                .andExpect(status().isUnauthorized());

        var admin = user("admin@example.test").roles("PLATFORM_ADMIN");
        JsonNode page = mapper.readTree(mvc.perform(get("/api/v1/admin/audit").with(admin)
                        .param("action", "SIGN_IN").param("outcome", "DENIED").param("actor", "Patient@Example.test"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(1, page.path("totalElements").asInt());
        assertEquals("patient@example.test", page.path("content").get(0).path("actorEmail").asText());
        assertTrue(page.path("content").get(0).has("clientIp"));

        String csv = mvc.perform(get("/api/v1/admin/audit/export").with(admin).param("action", "SIGN_IN"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String[] lines = csv.split("\n");
        assertEquals("occurred_at,action,outcome,actor_email,actor_role,patient_id,resource_id,client_ip", lines[0]);
        assertEquals(3, lines.length);
        assertTrue(csv.contains(",'=cmd|calc@example.test,"), "a value that starts like a formula is defused: " + csv);

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = 'AUDIT_SEARCH' AND outcome = 'ALLOWED'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = 'AUDIT_EXPORT' AND outcome = 'ALLOWED'", Integer.class));

        mvc.perform(get("/api/v1/admin/audit").with(user("patient@example.test").roles("PATIENT"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/audit/export").with(user("patient@example.test").roles("PATIENT"))).andExpect(status().isForbidden());
    }
}
