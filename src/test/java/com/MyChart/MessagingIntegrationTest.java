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

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:messaging-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class MessagingIntegrationTest {
    private static final String OWNER = "owner@example.test", OTHER = "other@example.test", PATIENT = "patient@example.test",
            STRANGER = "stranger@example.test";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;
    private String patientId, ownerId, otherId, base;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"messages", "message_threads", "refill_requests", "medications", "conditions",
                "allergies", "provider_facility_affiliations", "facilities", "access_events", "invitations",
                "password_reset_tokens", "staff_assignments", "staff_memberships", "patient_provider_grants", "appointments",
                "encounters", "patients", "provider_time_off", "provider_availability", "provider_applications", "providers",
                "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        ownerId = provider(OWNER, "Dr. Owner");
        otherId = provider(OTHER, "Dr. Other");
        provider(STRANGER, "Dr. Stranger");
        patientId = json(call(post("/api/v1/patients"), OWNER, "PROVIDER",
                Map.of("givenName", "Synthetic", "familyName", "Patient", "dateOfBirth", "1980-01-01"))
                .andExpect(status().isCreated()), "id");
        Account account = accounts.saveAndFlush(new Account(PATIENT, hasher.hash("synthetic record password"), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = CAST(? AS UUID)", account.getId(), patientId);
        base = "/api/v1/patients/" + patientId;
        clearInvocations(mail);
    }

    @Test
    void providersApproveRefillsUsingOneRefillAndMustExplainDenials() throws Exception {
        String medication = prescribe("Amlodipine", 1);
        String first = json(call(post(base + "/medications/" + medication + "/refill-requests"), PATIENT, "PATIENT", null)
                .andExpect(status().isCreated()), "id");

        call(get("/api/v1/inbox/refill-requests"), OWNER, "PROVIDER", null).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(first))
                .andExpect(jsonPath("$[0].patientName").value("Synthetic Patient"));
        call(get("/api/v1/inbox/refill-requests"), STRANGER, "PROVIDER", null).andExpect(jsonPath("$.length()").value(0));
        call(get("/api/v1/inbox/refill-requests"), PATIENT, "PATIENT", null).andExpect(status().isForbidden());

        String decide = base + "/refill-requests/" + first + "/decision";
        call(put(decide), PATIENT, "PATIENT", Map.of("decision", "APPROVED")).andExpect(status().isForbidden());
        call(put(decide), STRANGER, "PROVIDER", Map.of("decision", "APPROVED")).andExpect(status().isForbidden());
        call(put(decide), OWNER, "PROVIDER", Map.of("decision", "APPROVED")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decidedBy").value("Dr. Owner"))
                .andExpect(jsonPath("$.refillsLeft").value(0));
        call(put(decide), OWNER, "PROVIDER", Map.of("decision", "DENIED", "note", "Changed my mind"))
                .andExpect(status().isConflict());
        call(get("/api/v1/inbox/refill-requests"), OWNER, "PROVIDER", null).andExpect(jsonPath("$.length()").value(0));
        assertEquals(1, count("REFILL_DECIDE", "ALLOWED"));
        assertEquals(2, count("REFILL_DECIDE", "DENIED"));

        // No refills left: approving is refused, and a denial needs a reason the patient can read.
        String second = json(call(post(base + "/medications/" + medication + "/refill-requests"), PATIENT, "PATIENT", null)
                .andExpect(status().isCreated()), "id");
        String decideSecond = base + "/refill-requests/" + second + "/decision";
        call(put(decideSecond), OWNER, "PROVIDER", Map.of("decision", "APPROVED")).andExpect(status().isBadRequest());
        call(put(decideSecond), OWNER, "PROVIDER", Map.of("decision", "DENIED")).andExpect(status().isBadRequest());
        call(put(decideSecond), OWNER, "PROVIDER", Map.of("decision", "PENDING", "note", "x")).andExpect(status().isBadRequest());
        call(put(decideSecond), OWNER, "PROVIDER", Map.of("decision", "DENIED", "note", "Please book a visit to renew this."))
                .andExpect(status().isOk());
        call(get(base + "/refill-requests"), PATIENT, "PATIENT", null)
                .andExpect(jsonPath("$[0].status").value("DENIED"))
                .andExpect(jsonPath("$[0].decisionNote").value("Please book a visit to renew this."));

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeastOnce()).send(sent.capture());
        SimpleMailMessage notice = sent.getAllValues().getLast();
        assertEquals(PATIENT, notice.getTo()[0]);
        assertFalse(notice.getText().contains("Amlodipine"), "Emails never carry health details");
    }

    @Test
    void patientsAndTheirProvidersExchangeMessagesOthersCannotRead() throws Exception {
        String threadId = json(call(post("/api/v1/messages/threads"), PATIENT, "PATIENT",
                Map.of("providerId", ownerId, "subject", "Ankle still swollen", "body", "Is this normal after a week?"))
                .andExpect(status().isCreated()), "id");
        String thread = "/api/v1/messages/threads/" + threadId;

        // The provider's email says a message arrived, never what it says.
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        assertEquals(OWNER, sent.getValue().getTo()[0]);
        assertFalse(sent.getValue().getText().contains("Ankle"));

        call(get("/api/v1/messages/threads"), OWNER, "PROVIDER", null)
                .andExpect(jsonPath("$[0].unread").value(true))
                .andExpect(jsonPath("$[0].patientName").value("Synthetic Patient"));
        call(get("/api/v1/messages/threads"), PATIENT, "PATIENT", null).andExpect(jsonPath("$[0].unread").value(false));
        call(get(thread), OWNER, "PROVIDER", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[0].body").value("Is this normal after a week?"))
                .andExpect(jsonPath("$.canReply").value(true));
        call(get("/api/v1/messages/threads"), OWNER, "PROVIDER", null).andExpect(jsonPath("$[0].unread").value(false));

        call(post(thread + "/messages"), OWNER, "PROVIDER", Map.of("body", "Yes. Keep it raised; come in if it gets worse."))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.messages.length()").value(2));
        call(get("/api/v1/messages/threads"), PATIENT, "PATIENT", null)
                .andExpect(jsonPath("$[0].unread").value(true))
                .andExpect(jsonPath("$[0].preview").value("Yes. Keep it raised; come in if it gets worse."));

        // Outsiders, other roles and empty messages are refused.
        call(get(thread), STRANGER, "PROVIDER", null).andExpect(status().isForbidden());
        call(post(thread + "/messages"), STRANGER, "PROVIDER", Map.of("body", "hello")).andExpect(status().isForbidden());
        call(get(thread), "admin@example.test", "PLATFORM_ADMIN", null).andExpect(status().isForbidden());
        call(post(thread + "/messages"), PATIENT, "PATIENT", Map.of("body", "   ")).andExpect(status().isBadRequest());
        call(post(thread + "/messages"), PATIENT, "PATIENT", Map.of("body", "x".repeat(4001))).andExpect(status().isBadRequest());
        assertEquals(1, count("MESSAGE_READ", "DENIED"));
    }

    @Test
    void messagingFollowsTheCareTeam() throws Exception {
        // A patient can only write to providers who have their record.
        call(post("/api/v1/messages/threads"), PATIENT, "PATIENT",
                Map.of("providerId", otherId, "subject", "Hello", "body", "Hi")).andExpect(status().isBadRequest());
        call(post("/api/v1/messages/threads"), STRANGER, "PROVIDER",
                Map.of("patientId", patientId, "subject", "Hello", "body", "Hi")).andExpect(status().isForbidden());

        call(put("/api/v1/access/patients/" + patientId + "/providers/" + otherId), OWNER, "PROVIDER", null)
                .andExpect(status().is2xxSuccessful());
        String threadId = json(call(post("/api/v1/messages/threads"), OTHER, "PROVIDER",
                Map.of("patientId", patientId, "subject", "Your referral", "body", "I received your referral."))
                .andExpect(status().isCreated()), "id");
        String thread = "/api/v1/messages/threads/" + threadId;

        // When the record is no longer shared, the provider loses the thread and the patient keeps a closed copy.
        call(delete("/api/v1/access/patients/" + patientId + "/providers/" + otherId), OWNER, "PROVIDER", null)
                .andExpect(status().is2xxSuccessful());
        call(get(thread), OTHER, "PROVIDER", null).andExpect(status().isForbidden());
        call(get("/api/v1/messages/threads"), OTHER, "PROVIDER", null).andExpect(jsonPath("$.length()").value(0));
        call(get(thread), PATIENT, "PATIENT", null).andExpect(status().isOk()).andExpect(jsonPath("$.canReply").value(false));
        clearInvocations(mail);
        call(post(thread + "/messages"), PATIENT, "PATIENT", Map.of("body", "Thanks")).andExpect(status().isBadRequest());
        verify(mail, never()).send(any(SimpleMailMessage.class));
    }

    private String prescribe(String name, int refills) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", name, "dose", "5 mg",
                "instructions", "1 tablet by mouth every morning", "startedOn", "2026-03-14", "refills", refills));
        return json(call(post(base + "/medications"), OWNER, "PROVIDER", body).andExpect(status().isCreated()), "id");
    }

    private int count(String action, String outcome) {
        Integer found = jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = ? AND outcome = ?",
                Integer.class, action, outcome);
        return found == null ? 0 : found;
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String email, String role, Object body) throws Exception {
        request = request.with(user(email).roles(role)).with(csrf());
        if (body != null) request = request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return mvc.perform(request);
    }

    private String json(ResultActions result, String field) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString()).get(field).asText();
    }

    private String provider(String email, String displayName) {
        Account account = accounts.saveAndFlush(new Account(email, hasher.hash("synthetic record password"), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName(displayName);
        provider.setAccount(account);
        return providers.saveAndFlush(provider).getId().toString();
    }
}
