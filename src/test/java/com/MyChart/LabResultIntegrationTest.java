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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:lab-results-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class LabResultIntegrationTest {
    private static final String OWNER = "owner@example.test", STRANGER = "stranger@example.test", PATIENT = "patient@example.test";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"lab_result_components", "lab_results", "messages", "message_threads",
                "refill_requests", "medications", "conditions", "allergies", "provider_facility_affiliations", "facilities",
                "access_events", "invitations", "password_reset_tokens", "staff_assignments", "staff_memberships",
                "patient_provider_grants", "appointments", "encounters", "patients", "provider_time_off",
                "provider_availability", "provider_applications", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        provider(OWNER, "Dr. Owner");
        provider(STRANGER, "Dr. Stranger");
        String patient = json(call(post("/api/v1/patients"), OWNER, "PROVIDER",
                Map.of("givenName", "Synthetic", "familyName", "Patient", "dateOfBirth", "1980-01-01"))
                .andExpect(status().isCreated()), "id");
        Account account = accounts.saveAndFlush(new Account(PATIENT, hasher.hash("synthetic record password"), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = CAST(? AS UUID)", account.getId(), patient);
        base = "/api/v1/patients/" + patient + "/results";
        clearInvocations(mail);
    }

    @Test
    void valuesAreFlaggedAgainstTheirRangeByTheServer() throws Exception {
        call(post(base), OWNER, "PROVIDER", lipidPanel(false)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.components[0].flag").value("H"))
                .andExpect(jsonPath("$.components[0].range").value("< 200"))
                .andExpect(jsonPath("$.components[1].flag").value("L"))
                .andExpect(jsonPath("$.components[1].range").value("> 40"))
                .andExpect(jsonPath("$.components[2].flag").doesNotExist())
                .andExpect(jsonPath("$.components[2].range").value("0–150"))
                .andExpect(jsonPath("$.components[3].flag").value("A"))
                .andExpect(jsonPath("$.orderedBy").value("Dr. Owner"))
                .andExpect(jsonPath("$.released").value(false));

        Map<String, Object> reversed = lipidPanel(false);
        reversed.put("components", List.of(component("Glucose", "5.1", "mmol/L", 6.1, 3.9, false)));
        call(post(base), OWNER, "PROVIDER", reversed).andExpect(status().isBadRequest());
        Map<String, Object> future = lipidPanel(false);
        future.put("collectedAt", Instant.now().plus(2, ChronoUnit.DAYS).toString());
        call(post(base), OWNER, "PROVIDER", future).andExpect(status().isBadRequest());
        Map<String, Object> empty = lipidPanel(false);
        empty.put("components", List.of());
        call(post(base), OWNER, "PROVIDER", empty).andExpect(status().isBadRequest());
        call(post(base), STRANGER, "PROVIDER", lipidPanel(false)).andExpect(status().isForbidden());
        call(post(base), PATIENT, "PATIENT", lipidPanel(false)).andExpect(status().isForbidden());
    }

    @Test
    void patientsSeeAResultOnlyAfterItIsReleasedAndOpeningItMarksItSeen() throws Exception {
        String id = json(call(post(base), OWNER, "PROVIDER", lipidPanel(false)).andExpect(status().isCreated()), "id");
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$.length()").value(0));
        call(get(base + "/" + id), PATIENT, "PATIENT", null).andExpect(status().isNotFound());
        call(get(base), OWNER, "PROVIDER", null).andExpect(jsonPath("$[0].released").value(false));
        call(get(base), STRANGER, "PROVIDER", null).andExpect(status().isForbidden());
        verify(mail, never()).send(any(SimpleMailMessage.class));

        call(put(base + "/" + id + "/release"), PATIENT, "PATIENT", Map.of()).andExpect(status().isForbidden());
        call(put(base + "/" + id + "/release"), OWNER, "PROVIDER",
                Map.of("note", "Your cholesterol is a little high. Let's talk about diet at your next visit."))
                .andExpect(status().isOk()).andExpect(jsonPath("$.released").value(true));
        call(put(base + "/" + id + "/release"), OWNER, "PROVIDER", Map.of()).andExpect(status().isConflict());

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        assertEquals(PATIENT, sent.getValue().getTo()[0]);
        assertFalse(sent.getValue().getText().contains("cholesterol"), "Emails never carry health details");
        assertTrue(sent.getValue().getText().contains("#results"));

        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$[0].isNew").value(true))
                .andExpect(jsonPath("$[0].note").value("Your cholesterol is a little high. Let's talk about diet at your next visit."));
        call(get(base + "/" + id), OWNER, "PROVIDER", null).andExpect(jsonPath("$.isNew").value(true));
        call(get(base + "/" + id), PATIENT, "PATIENT", null).andExpect(status().isOk());
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$[0].isNew").value(false));
    }

    @Test
    void resultsCanBeFinalizedOrMarkedEnteredInErrorButNotDeleted() throws Exception {
        String id = json(call(post(base), OWNER, "PROVIDER", lipidPanel(true)).andExpect(status().isCreated()), "id");
        String status = base + "/" + id + "/status";
        call(put(status), OWNER, "PROVIDER", Map.of("status", "PRELIMINARY")).andExpect(status().isBadRequest());
        call(put(status), OWNER, "PROVIDER", Map.of("status", "FINAL")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FINAL"));
        call(put(status), OWNER, "PROVIDER", Map.of("status", "ENTERED_IN_ERROR")).andExpect(status().isOk());
        call(put(status), OWNER, "PROVIDER", Map.of("status", "FINAL")).andExpect(status().isBadRequest());
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$.length()").value(0));
        call(get(base), OWNER, "PROVIDER", null).andExpect(jsonPath("$.length()").value(0));
        call(delete(base + "/" + id), OWNER, "PROVIDER", null).andExpect(status().isMethodNotAllowed());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM lab_results", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = 'RESULT_RECORD'", Integer.class));
    }

    private Map<String, Object> lipidPanel(boolean release) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", "Lipid panel");
        body.put("collectedAt", Instant.now().minus(1, ChronoUnit.DAYS).toString());
        body.put("status", "PRELIMINARY");
        body.put("release", release);
        body.put("components", List.of(
                component("Total cholesterol", "212", "mg/dL", null, 200.0, false),
                component("HDL cholesterol", "38", "mg/dL", 40.0, null, false),
                component("Triglycerides", "140", "mg/dL", 0.0, 150.0, false),
                component("Hepatitis B surface antigen", "Positive", null, null, null, true)));
        return body;
    }

    private static Map<String, Object> component(String name, String value, String unit, Double low, Double high, boolean abnormal) {
        Map<String, Object> component = new HashMap<>();
        component.put("name", name);
        component.put("value", value);
        component.put("unit", unit);
        component.put("low", low);
        component.put("high", high);
        component.put("abnormal", abnormal);
        return component;
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String email, String role, Object body) throws Exception {
        request = request.with(user(email).roles(role)).with(csrf());
        if (body != null) request = request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return mvc.perform(request);
    }

    private String json(ResultActions result, String field) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString()).get(field).asText();
    }

    private void provider(String email, String displayName) {
        Account account = accounts.saveAndFlush(new Account(email, hasher.hash("synthetic record password"), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName(displayName);
        provider.setAccount(account);
        providers.saveAndFlush(provider);
    }
}
