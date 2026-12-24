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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:clinical-record-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ClinicalRecordIntegrationTest {
    private static final String OWNER = "owner@example.test", OTHER = "other@example.test", PATIENT = "patient@example.test";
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
        for (String table : new String[] {"refill_requests", "medications", "conditions", "allergies",
                "provider_facility_affiliations", "facilities", "access_events", "invitations", "staff_assignments",
                "staff_memberships", "patient_provider_grants", "appointments", "encounters", "patients",
                "provider_time_off", "provider_availability", "provider_applications", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        provider(OWNER, "Dr. Owner");
        provider(OTHER, "Dr. Other");
        String patient = json(call(post("/api/v1/patients"), OWNER, "PROVIDER",
                Map.of("givenName", "Synthetic", "familyName", "Patient", "dateOfBirth", "1980-01-01"))
                .andExpect(status().isCreated()), "id");
        Account account = accounts.saveAndFlush(new Account(PATIENT, hasher.hash("synthetic record password"), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = CAST(? AS UUID)", account.getId(), patient);
        base = "/api/v1/patients/" + patient;
    }

    @Test
    void providersWithAccessRecordAllergiesThatThePatientCanSee() throws Exception {
        Map<String, Object> penicillin = Map.of("substance", "Penicillin", "reaction", "Hives", "severity", "SEVERE");
        call(post(base + "/allergies"), OWNER, "PROVIDER", penicillin).andExpect(status().isCreated())
                .andExpect(jsonPath("$.recordedBy").value("Dr. Owner"));
        call(post(base + "/allergies"), OWNER, "PROVIDER", Map.of("substance", "penicillin", "severity", "MILD"))
                .andExpect(status().isConflict());
        call(post(base + "/allergies"), OWNER, "PROVIDER", Map.of("substance", "Peanuts", "severity", "EXTREME"))
                .andExpect(status().isBadRequest());

        call(post(base + "/allergies"), OTHER, "PROVIDER", penicillin).andExpect(status().isForbidden());
        call(post(base + "/allergies"), PATIENT, "PATIENT", penicillin).andExpect(status().isForbidden());
        call(get(base + "/allergies"), OTHER, "PROVIDER", null).andExpect(status().isForbidden());
        call(get(base + "/allergies"), PATIENT, "PATIENT", null).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].substance", contains("Penicillin")))
                .andExpect(jsonPath("$[0].severity").value("SEVERE"));

        assertEquals(1, count("ALLERGY_RECORD", "ALLOWED"));
        assertEquals(2, count("ALLERGY_RECORD", "DENIED"));
        assertEquals(1, count("ALLERGY_LIST", "DENIED"));
    }

    @Test
    void conditionsAreCodedResolvedAndCorrectedButNeverDeleted() throws Exception {
        String hypertension = json(call(post(base + "/conditions"), OWNER, "PROVIDER",
                Map.of("name", "High blood pressure", "icd10Code", "i10", "onsetDate", "2025-03-14"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.icd10Code").value("I10"))
                .andExpect(jsonPath("$.since").value("2025-03-14")), "id");
        String mistake = json(call(post(base + "/conditions"), OWNER, "PROVIDER", Map.of("name", "Wrong patient entry"))
                .andExpect(status().isCreated()), "id");
        call(post(base + "/conditions"), OWNER, "PROVIDER", Map.of("name", "Bad code", "icd10Code", "hello"))
                .andExpect(status().isBadRequest());
        call(post(base + "/conditions"), OWNER, "PROVIDER",
                Map.of("name", "Future", "onsetDate", LocalDate.now().plusDays(5).toString()))
                .andExpect(status().isBadRequest());

        call(put(base + "/conditions/" + hypertension + "/status"), OWNER, "PROVIDER", Map.of("status", "RESOLVED"))
                .andExpect(status().isOk());
        call(put(base + "/conditions/" + mistake + "/status"), OWNER, "PROVIDER", Map.of("status", "ENTERED_IN_ERROR"))
                .andExpect(status().isOk());
        call(put(base + "/conditions/" + mistake + "/status"), OWNER, "PROVIDER", Map.of("status", "ACTIVE"))
                .andExpect(status().isBadRequest());

        call(get(base + "/conditions"), PATIENT, "PATIENT", null).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", contains("High blood pressure")))
                .andExpect(jsonPath("$[0].status").value("RESOLVED"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM conditions", Integer.class));
    }

    @Test
    void patientsRequestRefillsOncePerMedication() throws Exception {
        Map<String, Object> amlodipine = new HashMap<>(Map.of("name", "Amlodipine", "dose", "5 mg tablet",
                "instructions", "1 tablet by mouth every morning", "startedOn", "2026-03-14", "refills", 2));
        String medication = json(call(post(base + "/medications"), OWNER, "PROVIDER", amlodipine)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.prescribedBy").value("Dr. Owner")), "id");
        amlodipine.put("refills", 13);
        call(post(base + "/medications"), OWNER, "PROVIDER", amlodipine).andExpect(status().isBadRequest());

        String refill = base + "/medications/" + medication + "/refill-requests";
        call(post(refill), OWNER, "PROVIDER", null).andExpect(status().isForbidden());
        call(post(refill), PATIENT, "PATIENT", null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.medicationName").value("Amlodipine"));
        call(post(refill), PATIENT, "PATIENT", null).andExpect(status().isConflict());
        call(get(base + "/medications"), PATIENT, "PATIENT", null)
                .andExpect(jsonPath("$[0].refillPending").value(true));
        call(get(base + "/refill-requests"), OWNER, "PROVIDER", null)
                .andExpect(jsonPath("$[*].medicationName", contains("Amlodipine")));

        call(put(base + "/medications/" + medication + "/status"), OWNER, "PROVIDER", Map.of("status", "STOPPED"))
                .andExpect(status().isOk());
        call(get(base + "/medications"), PATIENT, "PATIENT", null).andExpect(jsonPath("$").isEmpty());
        call(post(refill), PATIENT, "PATIENT", null).andExpect(status().isBadRequest());
    }

    @Test
    void sectionsWithoutAnEndpointAnswer404NotForbidden() throws Exception {
        call(get(base + "/imaging"), PATIENT, "PATIENT", null).andExpect(status().isNotFound());
        call(get(base + "/invoices"), OWNER, "PROVIDER", null).andExpect(status().isNotFound());
    }

    @Test
    void concurrentRefillRequestsCreateOnlyOnePendingRequest() throws Exception {
        String medication = prescribeForRefill();
        String path = base + "/medications/" + medication + "/refill-requests";
        List<Integer> statuses = concurrentStatuses(path, PATIENT, "PATIENT", null);
        assertEquals(List.of(201, 409), statuses.stream().sorted().toList());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM refill_requests", Integer.class));
    }

    @Test
    void concurrentRefillDecisionsConsumeOneRefillAndKeepTheFirstAnswer() throws Exception {
        String medication = prescribeForRefill();
        String refill = json(call(post(base + "/medications/" + medication + "/refill-requests"), PATIENT, "PATIENT", null)
                .andExpect(status().isCreated()), "id");
        List<Integer> statuses = concurrentStatuses(base + "/refill-requests/" + refill + "/decision",
                OWNER, "PROVIDER", Map.of("decision", "APPROVED"));
        assertEquals(List.of(200, 409), statuses.stream().sorted().toList());
        assertEquals(1, jdbc.queryForObject("SELECT refills_left FROM medications", Integer.class));
        assertEquals(1, count("REFILL_DECIDE", "ALLOWED"));
        call(put(base + "/refill-requests/" + refill + "/decision"), OWNER, "PROVIDER",
                Map.of("decision", "DENIED", "note", "Synthetic competing answer")).andExpect(status().isConflict());
        assertEquals("APPROVED", jdbc.queryForObject("SELECT status FROM refill_requests", String.class));
    }

    private String prescribeForRefill() throws Exception {
        return json(call(post(base + "/medications"), OWNER, "PROVIDER", Map.of("name", "Synthetic medication", "dose", "Synthetic dose",
                "instructions", "Synthetic instructions", "startedOn", "2026-03-14", "refills", 2))
                .andExpect(status().isCreated()), "id");
    }

    private List<Integer> concurrentStatuses(String path, String email, String role, Object body) throws Exception {
        try (var workers = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            var first = workers.submit(() -> {
                start.await();
                return call(body == null ? post(path) : put(path), email, role, body).andReturn().getResponse().getStatus();
            });
            var second = workers.submit(() -> {
                start.await();
                return call(body == null ? post(path) : put(path), email, role, body).andReturn().getResponse().getStatus();
            });
            start.countDown();
            return List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
        }
    }

    private int count(String action, String outcome) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = ? AND outcome = ?",
                Integer.class, action, outcome);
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
