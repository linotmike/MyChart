package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.services.SmsService;
import com.MyChart.sms.SmsGateway;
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

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:sms-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false", "mychart.jobs.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class SmsIntegrationTest {
    private static final String OWNER = "owner@example.test", PATIENT = "patient@example.test";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SmsService sms;
    @MockitoBean private JavaMailSender mail;
    @MockitoBean private SmsGateway gateway;
    private String patientId, base, providerId;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"sms_messages", "payment_events", "payments", "bills", "lab_result_components", "lab_results", "messages",
                "message_threads", "refill_requests", "medications", "conditions", "allergies", "provider_facility_affiliations",
                "facilities", "access_events", "invitations", "password_reset_tokens", "staff_assignments", "staff_memberships",
                "patient_provider_grants", "appointments", "encounters", "patients", "provider_time_off",
                "provider_availability", "provider_applications", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        Account owner = accounts.saveAndFlush(new Account(OWNER, hasher.hash("synthetic record password"), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Owner");
        provider.setAccount(owner);
        providerId = providers.saveAndFlush(provider).getId().toString();
        patientId = json(call(post("/api/v1/patients"), OWNER, "PROVIDER", Map.of("givenName", "Synthetic", "familyName", "Patient",
                "dateOfBirth", "1980-01-01")).andExpect(status().isCreated()), "id");
        Account account = accounts.saveAndFlush(new Account(PATIENT, hasher.hash("synthetic record password"), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = CAST(? AS UUID)", account.getId(), patientId);
        base = "/api/v1/patients/" + patientId;
        reset(gateway);
        when(gateway.send(anyString(), anyString())).thenReturn("provider-id");
    }

    @Test
    void onlyThePatientCanOptInAndOnlyWithAPhoneNumber() throws Exception {
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isBadRequest());
        setPhone("0911234567");
        call(put(base + "/sms-preference"), OWNER, "PROVIDER", Map.of("optIn", true)).andExpect(status().isForbidden());
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.smsOptIn").value(true));
        assertEquals(1, count("NOTICE"), "A confirmation text is queued");

        // Consent was for that number: changing the number turns texts off.
        setPhone("0922334455");
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$.smsOptIn").value(false));
    }

    @Test
    void remindersGoOutOnceForVisitsInTheNext24HoursAndNeverCarryHealthDetails() throws Exception {
        setPhone("0911234567");
        UUID soon = appointment(Instant.now().plus(5, ChronoUnit.HOURS));
        appointment(Instant.now().plus(3, ChronoUnit.DAYS));
        assertEquals(0, sms.queueReminders(), "No reminders before the patient opts in");

        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk());
        assertEquals(1, sms.queueReminders());
        assertEquals(0, sms.queueReminders(), "Each visit is reminded once");
        String reminder = jdbc.queryForObject("SELECT body FROM sms_messages WHERE appointment_id = ?", String.class, soon);
        assertTrue(reminder.contains("Addis Ababa time"));
        assertFalse(reminder.contains("Dr. Owner"), "No provider names in texts");

        assertEquals(2, sms.dispatch());
        verify(gateway, times(2)).send(eq("+251911234567"), anyString());
        assertEquals(0, sms.dispatch(), "Sent texts are not sent again");
        call(get(base + "/texts"), PATIENT, "PATIENT", null).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("SENT"));
    }

    @Test
    void aFailedSendIsRetriedThreeTimesThenGivenUp() throws Exception {
        setPhone("0911234567");
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk());
        when(gateway.send(anyString(), anyString())).thenThrow(new SmsGateway.SmsException("Insufficient balance"));
        for (int run = 0; run < 5; run++) sms.dispatch();
        verify(gateway, times(3)).send(anyString(), anyString());
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM sms_messages", String.class));
    }

    @Test
    void queuedTextsAreNotSentAfterOptOutOrPhoneChanges() throws Exception {
        setPhone("0911234567");
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk());
        appointment(Instant.now().plus(5, ChronoUnit.HOURS));
        sms.queueReminders();
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", false)).andExpect(status().isOk());
        assertEquals(0, sms.dispatch());
        verifyNoInteractions(gateway);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sms_messages WHERE status = 'CANCELLED'", Integer.class));

        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk());
        setPhone("0922334455");
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk());
        assertEquals(1, sms.dispatch(), "Only the new number's opt-in confirmation is eligible");
        verify(gateway).send(eq("+251922334455"), anyString());
        verify(gateway, never()).send(eq("+251911234567"), anyString());
    }

    @Test
    void cancelledRescheduledAndStartedVisitsDoNotSendStaleReminders() throws Exception {
        setPhone("0911234567");
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk());
        UUID cancelled = appointment(Instant.now().plus(5, ChronoUnit.HOURS));
        UUID moved = appointment(Instant.now().plus(6, ChronoUnit.HOURS));
        UUID started = appointment(Instant.now().plus(7, ChronoUnit.HOURS));
        assertEquals(3, sms.queueReminders());
        call(post(base + "/appointments/" + cancelled + "/cancel"), PATIENT, "PATIENT", null).andExpect(status().isOk());
        jdbc.update("UPDATE appointments SET starts_at = ? WHERE id = ?", Timestamp.from(Instant.now().plus(3, ChronoUnit.DAYS)), moved);
        Timestamp past = Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS));
        jdbc.update("UPDATE appointments SET starts_at = ? WHERE id = ?", past, started);
        jdbc.update("UPDATE sms_messages SET appointment_starts_at = ? WHERE appointment_id = ?", past, started);
        assertEquals(1, sms.dispatch(), "Only the opt-in confirmation remains eligible");
        verify(gateway, times(1)).send(anyString(), anyString());
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM sms_messages WHERE status = 'CANCELLED'", Integer.class));

        jdbc.update("UPDATE appointments SET starts_at = ? WHERE id = ?", Timestamp.from(Instant.now().plus(10, ChronoUnit.HOURS)), moved);
        assertEquals(1, sms.queueReminders(), "The rescheduled time needs a fresh reminder");
        assertEquals(0, sms.queueReminders(), "The same rescheduled time is not queued twice");
        assertEquals(1, sms.dispatch());
    }

    @Test
    void patientAlertsAreTextedOnlyWithConsent() throws Exception {
        setPhone("0911234567");
        String thread = json(call(post("/api/v1/messages/threads"), OWNER, "PROVIDER",
                Map.of("patientId", patientId, "subject", "Your visit", "body", "Your blood pressure looked good.")).andExpect(status().isCreated()), "id");
        assertEquals(0, count("NOTICE"));
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk());
        call(post("/api/v1/messages/threads/" + thread + "/messages"), OWNER, "PROVIDER", Map.of("body", "Keep it up.")).andExpect(status().isCreated());
        assertEquals(2, count("NOTICE"));
        List<String> bodies = jdbc.queryForList("SELECT body FROM sms_messages", String.class);
        assertTrue(bodies.stream().noneMatch(body -> body.contains("blood pressure") || body.contains("Keep it up")));
        call(get(base + "/texts"), "stranger@example.test", "PROVIDER", null).andExpect(status().isForbidden());
    }

    @Test
    void patientsWhoChooseAmharicGetRemindersInTheEthiopianCalendarAndClock() throws Exception {
        setPhone("0911234567");
        call(put(base + "/language"), PATIENT, "PATIENT", Map.of("language", "fr")).andExpect(status().isBadRequest());
        call(put(base + "/language"), OWNER, "PROVIDER", Map.of("language", "am")).andExpect(status().isForbidden());
        call(put(base + "/language"), PATIENT, "PATIENT", Map.of("language", "am")).andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredLanguage").value("am"));
        call(put(base + "/sms-preference"), PATIENT, "PATIENT", Map.of("optIn", true)).andExpect(status().isOk());

        // The next 09:30 in Addis Ababa, which is within the reminder window.
        java.time.ZoneId addis = java.time.ZoneId.of("Africa/Addis_Ababa");
        java.time.ZonedDateTime visit = java.time.ZonedDateTime.now(addis).withHour(9).withMinute(30).withSecond(0).withNano(0);
        if (!visit.toInstant().isAfter(Instant.now())) visit = visit.plusDays(1);
        UUID id = appointment(visit.toInstant());
        assertEquals(1, sms.queueReminders());
        String reminder = jdbc.queryForObject("SELECT body FROM sms_messages WHERE appointment_id = ?", String.class, id);
        assertTrue(reminder.startsWith("MyChart ኢትዮጵያ"), reminder);
        assertTrue(reminder.contains("ጠዋት 3:30"), "Ethiopian clock: " + reminder);
        assertTrue(reminder.contains("9:30 AM"), "International time too: " + reminder);
        assertTrue(reminder.contains(com.MyChart.utils.EthiopianCalendar.amharicDate(visit.toLocalDate())), reminder);

        String thread = json(call(post("/api/v1/messages/threads"), OWNER, "PROVIDER",
                Map.of("patientId", patientId, "subject", "Hello", "body", "Hello")).andExpect(status().isCreated()), "id");
        assertTrue(thread.length() > 0);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sms_messages WHERE body LIKE ?", Integer.class, "%የሕክምና ቡድንዎ መልዕክት%"));
    }

    private void setPhone(String phone) throws Exception {
        call(put(base + "/identifiers"), PATIENT, "PATIENT", Map.of("phoneNumber", phone)).andExpect(status().isOk());
    }

    private UUID appointment(Instant startsAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO appointments (id, patient_id, provider_id, starts_at, ends_at, status, created_at) "
                        + "VALUES (?, CAST(? AS UUID), CAST(? AS UUID), ?, ?, 'SCHEDULED', ?)", id, patientId, providerId,
                Timestamp.from(startsAt), Timestamp.from(startsAt.plus(30, ChronoUnit.MINUTES)), Timestamp.from(Instant.now()));
        return id;
    }

    private int count(String kind) {
        Integer found = jdbc.queryForObject("SELECT COUNT(*) FROM sms_messages WHERE kind = ?", Integer.class, kind);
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
}
