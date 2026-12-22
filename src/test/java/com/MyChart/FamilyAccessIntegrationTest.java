package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:family-access-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false", "mychart.jobs.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class FamilyAccessIntegrationTest {
    private static final String OWNER = "owner@example.test", OTHER = "other@example.test", PATIENT = "patient@example.test",
            PARENT = "parent@example.test", PASSWORD = "synthetic family password";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;
    private String adult, child, otherProviderId;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"patient_proxies", "sms_messages", "payment_events", "payments", "bills", "lab_result_components",
                "lab_results", "messages", "message_threads", "refill_requests", "medications", "conditions", "allergies",
                "provider_facility_affiliations", "facilities", "access_events", "invitations", "password_reset_tokens",
                "staff_assignments", "staff_memberships", "patient_provider_grants", "appointments", "encounters", "patients",
                "provider_time_off", "provider_availability", "provider_applications", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        provider(OWNER, "Dr. Owner");
        otherProviderId = provider(OTHER, "Dr. Other");
        adult = patient("Abebe", "1980-01-01");
        child = patient("Lidya", "2019-05-01");
        Account account = accounts.saveAndFlush(new Account(PATIENT, hasher.hash(PASSWORD), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = CAST(? AS UUID)", account.getId(), adult);
        clearInvocations(mail);
    }

    @Test
    void aPatientGivesFamilyAccessThatTheProxyAcceptsAndUses() throws Exception {
        String base = "/api/v1/patients/" + adult;
        call(post(base + "/proxies"), PATIENT, "PATIENT", Map.of("email", PATIENT, "relationship", "CHILD")).andExpect(status().isBadRequest());
        String proxyId = json(call(post(base + "/proxies"), PATIENT, "PATIENT", Map.of("email", "Parent@Example.test", "relationship", "CHILD"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("PENDING")), "id");
        call(post(base + "/proxies"), PATIENT, "PATIENT", Map.of("email", PARENT, "relationship", "CHILD")).andExpect(status().isConflict());
        String token = emailedToken();

        call(get(base), PARENT, "PATIENT", null).andExpect(status().isForbidden());
        accept(token, "someone.else@example.test").andExpect(status().isBadRequest());
        accept(token, PARENT).andExpect(status().isNoContent());
        accept(token, PARENT).andExpect(status().isBadRequest());

        call(get(base), PARENT, "PATIENT", null).andExpect(status().isOk());
        call(get("/api/v1/patients"), PARENT, "PATIENT", null).andExpect(jsonPath("$.content.length()").value(1));
        call(get(base + "/proxies"), PATIENT, "PATIENT", null).andExpect(jsonPath("$[0].state").value("ACTIVE"));
        // A proxy acts for the patient but cannot hand out access or change sharing.
        call(post(base + "/proxies"), PARENT, "PATIENT", Map.of("email", "third@example.test", "relationship", "OTHER")).andExpect(status().isForbidden());
        call(put("/api/v1/access/patients/" + adult + "/providers/" + otherProviderId), PARENT, "PATIENT", null).andExpect(status().isForbidden());
        // What the proxy opens is in the patient's access log under the proxy's own email.
        call(get(base + "/access-log"), PATIENT, "PATIENT", null)
                .andExpect(jsonPath("$.content[?(@.actorEmail == '" + PARENT + "')]").isNotEmpty());

        call(delete(base + "/proxies/" + proxyId), PATIENT, "PATIENT", null).andExpect(jsonPath("$.state").value("REVOKED"));
        call(get(base), PARENT, "PATIENT", null).andExpect(status().isForbidden());
    }

    @Test
    void aDoctorGivesAParentAccessToAChildAndTheParentSeesBothRecords() throws Exception {
        String base = "/api/v1/patients/" + child;
        call(post(base + "/proxies"), OTHER, "PROVIDER", Map.of("email", PATIENT, "relationship", "PARENT")).andExpect(status().isForbidden());
        call(post(base + "/proxies"), OWNER, "PROVIDER", Map.of("email", PATIENT, "relationship", "PARENT")).andExpect(status().isCreated());
        String token = emailedToken();
        // An existing account must prove it is theirs.
        mvc.perform(post("/api/v1/proxies/accept").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("token", token, "email", PATIENT, "password", "not the right password"))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/proxies/accept").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("token", token, "email", PATIENT, "password", PASSWORD))))
                .andExpect(status().isNoContent());

        call(get("/api/v1/patients"), PATIENT, "PATIENT", null).andExpect(jsonPath("$.content.length()").value(2));
        String thread = json(call(post("/api/v1/messages/threads"), PATIENT, "PATIENT", Map.of("patientId", child,
                "providerId", json(call(get("/api/v1/access/context"), PATIENT, "PATIENT", null), "providers", 0, "id"),
                "subject", "Lidya's fever", "body", "She has had a fever since last night.")).andExpect(status().isCreated()), "patientId");
        assertEquals(child, thread);
        // The proxy (not the doctor) can step back.
        String proxyId = json(call(get(base + "/proxies"), OWNER, "PROVIDER", null), 0, "id");
        call(delete(base + "/proxies/" + proxyId), OTHER, "PROVIDER", null).andExpect(status().isForbidden());
        call(delete(base + "/proxies/" + proxyId), PATIENT, "PATIENT", null).andExpect(status().isOk());
        call(get("/api/v1/patients"), PATIENT, "PATIENT", null).andExpect(jsonPath("$.content.length()").value(1));
    }

    @Test
    void doctorsAndAdministratorsCannotAcceptFamilyAccess() throws Exception {
        call(post("/api/v1/patients/" + child + "/proxies"), OWNER, "PROVIDER", Map.of("email", OTHER, "relationship", "GUARDIAN"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/proxies/accept").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("token", emailedToken(), "email", OTHER, "password", PASSWORD))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void patientsDecideWhichDoctorsSeeTheirRecord() throws Exception {
        String record = "/api/v1/patients/" + adult;
        call(get(record), OTHER, "PROVIDER", null).andExpect(status().isForbidden());
        call(put("/api/v1/access/patients/" + adult + "/providers/" + otherProviderId), PATIENT, "PATIENT", null).andExpect(status().is2xxSuccessful());
        call(get(record), OTHER, "PROVIDER", null).andExpect(status().isOk());
        call(delete("/api/v1/access/patients/" + adult + "/providers/" + otherProviderId), PATIENT, "PATIENT", null).andExpect(status().is2xxSuccessful());
        call(get(record), OTHER, "PROVIDER", null).andExpect(status().isForbidden());
        // Patients can't share someone else's record.
        call(put("/api/v1/access/patients/" + child + "/providers/" + otherProviderId), PATIENT, "PATIENT", null).andExpect(status().isForbidden());
    }

    private String emailedToken() {
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeastOnce()).send(sent.capture());
        Matcher match = Pattern.compile("#proxy=([A-Za-z0-9_-]{43})").matcher(sent.getAllValues().getLast().getText());
        assertTrue(match.find());
        return match.group(1);
    }

    private ResultActions accept(String token, String email) throws Exception {
        return mvc.perform(post("/api/v1/proxies/accept").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("token", token, "email", email, "password", PASSWORD))));
    }

    private String patient(String givenName, String dateOfBirth) throws Exception {
        return json(call(post("/api/v1/patients"), OWNER, "PROVIDER", Map.of("givenName", givenName, "familyName", "Synthetic",
                "dateOfBirth", dateOfBirth)).andExpect(status().isCreated()), "id");
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String email, String role, Object body) throws Exception {
        request = request.with(user(email).roles(role)).with(csrf());
        if (body != null) request = request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return mvc.perform(request);
    }

    private String json(ResultActions result, Object... path) throws Exception {
        var node = mapper.readTree(result.andReturn().getResponse().getContentAsString());
        for (Object step : path) node = step instanceof Integer index ? node.get(index) : node.get((String) step);
        return node.asText();
    }

    private String provider(String email, String displayName) {
        Account account = accounts.saveAndFlush(new Account(email, hasher.hash(PASSWORD), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName(displayName);
        provider.setAccount(account);
        return providers.saveAndFlush(provider).getId().toString();
    }
}
