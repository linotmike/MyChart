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

import java.time.LocalDate;
import java.time.Year;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:billing-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false", "mychart.payments.provider=sandbox"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class BillingIntegrationTest {
    private static final String OWNER = "owner@example.test", STRANGER = "stranger@example.test", PATIENT = "patient@example.test";

    @Test
    void institutionalFinanceRequiresMembershipAsWellAsPatientAccess() throws Exception {
        accounts.saveAndFlush(new Account("admin@example.test", "synthetic", AccountRole.PLATFORM_ADMIN));
        var facility = mapper.readTree(call(post("/api/v1/admin/facilities"), "admin@example.test", "PLATFORM_ADMIN",
                Map.of("name", "Synthetic Institution", "type", "CLINIC", "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String institution = facility.get("organizationId").asText();
        Map<String, Object> invoice = Map.of("description", "Institution invoice", "serviceDate", LocalDate.now().toString(),
                "dueDate", LocalDate.now().toString(), "amountEtb", "100", "facilityId", facility.get("id").asText());
        call(post(base), OWNER, "PROVIDER", invoice).andExpect(status().isForbidden());
        String member = json(call(post("/api/v1/organizations/" + institution + "/members"), "admin@example.test", "PLATFORM_ADMIN",
                Map.of("email", OWNER, "role", "BILLING")).andExpect(status().isCreated()), "id");
        String bill = json(call(post(base), OWNER, "PROVIDER", invoice).andExpect(status().isCreated()), "id");
        String txRef = json(call(post(base + "/" + bill + "/payments"), PATIENT, "PATIENT", null)
                .andExpect(status().isCreated()), "txRef");
        call(put("/api/v1/admin/facilities/" + facility.get("id").asText() + "/capabilities"), "admin@example.test", "PLATFORM_ADMIN",
                Map.of("clinical", "NATIVE", "scheduling", "NATIVE", "refills", "NATIVE", "billing", "DISABLED"))
                .andExpect(status().isOk());
        call(post(base), OWNER, "PROVIDER", invoice).andExpect(status().isBadRequest());
        call(post(base + "/" + bill + "/payments"), PATIENT, "PATIENT", null).andExpect(status().isBadRequest());
        call(get(base + "/facilities"), OWNER, "PROVIDER", null).andExpect(jsonPath("$.length()").value(0));
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$[0].paymentAllowed").value(false));
        ((com.MyChart.payments.SandboxGateway) gateway).complete(txRef, true);
        billing.reconcile(txRef);
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$[0].status").value("PAID"));
        call(post("/api/v1/organizations/" + institution + "/members"), "admin@example.test", "PLATFORM_ADMIN",
                Map.of("email", STRANGER, "role", "BILLING")).andExpect(status().isCreated());
        call(get(base), STRANGER, "PROVIDER", null).andExpect(status().isForbidden());
        String strangerProvider = providers.findByAccount_Email(STRANGER).orElseThrow().getId().toString();
        call(put("/api/v1/access/patients/" + patientId + "/providers/" + strangerProvider), OWNER, "PROVIDER", null)
                .andExpect(status().isNoContent());
        call(get(base), STRANGER, "PROVIDER", null).andExpect(jsonPath("$.length()").value(1));
        String independent = bill("50");
        call(put(base + "/" + independent + "/void"), STRANGER, "PROVIDER", Map.of("reason", "Not my bill"))
                .andExpect(status().isForbidden());
        call(delete("/api/v1/organizations/" + institution + "/members/" + member), "admin@example.test", "PLATFORM_ADMIN", null)
                .andExpect(status().isNoContent());
        call(put(base + "/" + bill + "/void"), OWNER, "PROVIDER", Map.of("reason", "Membership revoked"))
                .andExpect(status().isForbidden());
        call(get("/api/v1/patients/" + patientId), OWNER, "PROVIDER", null).andExpect(status().isOk());
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$.length()").value(2));
        call(get(base), OWNER, "PROVIDER", null).andExpect(jsonPath("$.length()").value(1));
        jdbc.update("UPDATE organizations SET status = 'SUSPENDED' WHERE id = CAST(? AS UUID)", institution);
        call(put(base + "/" + bill + "/void"), STRANGER, "PROVIDER", Map.of("reason", "Institution suspended"))
                .andExpect(status().isForbidden());
    }

    @Test
    void cliniciansBillAndOnlyThePatientPays() throws Exception {
        call(post(base), PATIENT, "PATIENT", Map.of("description", "x", "serviceDate", LocalDate.now().toString(),
                "dueDate", LocalDate.now().toString(), "amountEtb", "10")).andExpect(status().isForbidden());
        call(post(base), STRANGER, "PROVIDER", Map.of("description", "x", "serviceDate", LocalDate.now().toString(),
                "dueDate", LocalDate.now().toString(), "amountEtb", "10")).andExpect(status().isForbidden());
        for (String amount : new String[] {"0", "-5", "10.555", "1000000.01"}) {
            call(post(base), OWNER, "PROVIDER", Map.of("description", "x", "serviceDate", LocalDate.now().toString(),
                    "dueDate", LocalDate.now().toString(), "amountEtb", amount)).andExpect(status().isBadRequest());
        }
        call(post(base), OWNER, "PROVIDER", Map.of("description", "x", "serviceDate", LocalDate.now().toString(),
                "dueDate", LocalDate.now().minusDays(1).toString(), "amountEtb", "10")).andExpect(status().isBadRequest());
        // Late evening in UTC is already tomorrow in Addis Ababa: that date is today for the clinic, not the future.
        LocalDate addisToday = LocalDate.now(java.time.ZoneId.of("Africa/Addis_Ababa"));
        call(post(base), OWNER, "PROVIDER", Map.of("description", "Late visit", "serviceDate", addisToday.toString(),
                "dueDate", addisToday.toString(), "amountEtb", "10")).andExpect(status().isCreated());
        call(post(base), OWNER, "PROVIDER", Map.of("description", "x", "serviceDate", addisToday.plusDays(1).toString(),
                "dueDate", addisToday.plusDays(1).toString(), "amountEtb", "10")).andExpect(status().isBadRequest());

        String id = bill("1450.50");
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$[?(@.id == '" + id + "')].amountEtb").value(1450.50))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].facility").value("Dr. Owner"));
        call(post(base + "/" + id + "/payments"), OWNER, "PROVIDER", Map.of()).andExpect(status().isForbidden());
        call(get(base), STRANGER, "PROVIDER", null).andExpect(status().isForbidden());
    }

    @Test
    void aConfirmedPaymentMarksTheBillPaidWithTheNextReceiptNumber() throws Exception {
        String id = bill("600");
        String txRef = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", Map.of("method", "TELEBIRR"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.sandbox").value(true)), "txRef");
        assertTrue(txRef.matches("MC-[A-Z0-9]{20}"));
        call(post("/api/v1/payments/" + txRef + "/check"), PATIENT, "PATIENT", null).andExpect(jsonPath("$.status").value("PENDING"));
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$[0].pendingTxRef").value(txRef));
        call(post(base + "/" + id + "/void"), OWNER, "PROVIDER", Map.of("reason", "x")).andExpect(status().isMethodNotAllowed());
        call(put(base + "/" + id + "/void"), OWNER, "PROVIDER", Map.of("reason", "Entered twice")).andExpect(status().isConflict());

        call(post("/api/v1/payments/sandbox/" + txRef), STRANGER, "PROVIDER", Map.of("success", true)).andExpect(status().isForbidden());
        clearInvocations(mail);
        // Receipt numbers are shared by every bill in the database, so other tests may have used some already.
        String receipt = json(call(post("/api/v1/payments/sandbox/" + txRef), PATIENT, "PATIENT", Map.of("success", true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.bill.status").value("PAID")), "bill", "receipt");
        assertTrue(receipt.matches("MC-" + Year.now().getValue() + "-\\d{6}"), receipt);
        int number = Integer.parseInt(receipt.substring(receipt.length() - 6));
        call(post("/api/v1/payments/" + txRef + "/check"), PATIENT, "PATIENT", null).andExpect(jsonPath("$.bill.status").value("PAID"));
        call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", Map.of()).andExpect(status().isConflict());

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        assertTrue(sent.getValue().getSubject().contains(receipt));
        assertTrue(sent.getValue().getText().contains("ETB 600.00"));

        String second = bill("75");
        String secondRef = json(call(post(base + "/" + second + "/payments"), PATIENT, "PATIENT", null).andExpect(status().isCreated()), "txRef");
        call(post("/api/v1/payments/sandbox/" + secondRef), PATIENT, "PATIENT", Map.of("success", true))
                .andExpect(jsonPath("$.bill.receipt").value(String.format("MC-%d-%06d", Year.now().getValue(), number + 1)));
    }

    @Test
    void aDeclinedPaymentLeavesTheBillDueAndUnpaidBillsCanBeVoided() throws Exception {
        String id = bill("200");
        String txRef = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", null).andExpect(status().isCreated()), "txRef");
        call(post("/api/v1/payments/sandbox/" + txRef), PATIENT, "PATIENT", Map.of("success", false))
                .andExpect(jsonPath("$.status").value("FAILED")).andExpect(jsonPath("$.bill.status").value("DUE"));
        call(put(base + "/" + id + "/void"), PATIENT, "PATIENT", Map.of("reason", "x")).andExpect(status().isForbidden());
        call(put(base + "/" + id + "/void"), OWNER, "PROVIDER", Map.of("reason", " ")).andExpect(status().isBadRequest());
        call(put(base + "/" + id + "/void"), OWNER, "PROVIDER", Map.of("reason", "Covered by insurance"))
                .andExpect(jsonPath("$.status").value("VOID")).andExpect(jsonPath("$.voidReason").value("Covered by insurance"));
        call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", null).andExpect(status().isConflict());
    }

    @Test
    void pressingPayAgainOffersTheSameCheckoutInsteadOfASecondOne() throws Exception {
        String id = bill("300");
        String first = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", Map.of("method", "TELEBIRR"))
                .andExpect(status().isCreated()), "txRef");
        String again = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", Map.of("method", "TELEBIRR"))
                .andExpect(status().isCreated()), "txRef");
        assertEquals(first, again);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payments", Integer.class));
        assertEquals(List.of("STARTED", "REUSED"), jdbc.queryForList("SELECT event FROM payment_events ORDER BY occurred_at", String.class));
    }

    @Test
    void anOldCheckoutPaidLateIsFlaggedAndRefundedByBillingStaff() throws Exception {
        String id = bill("500");
        String old = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", null).andExpect(status().isCreated()), "txRef");
        jdbc.update("UPDATE payments SET created_at = ? WHERE tx_ref = ?", java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(7200)), old);
        String fresh = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", null).andExpect(status().isCreated()), "txRef");
        assertNotEquals(old, fresh);
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM payments WHERE tx_ref = ?", String.class, old));
        call(post("/api/v1/payments/sandbox/" + fresh), PATIENT, "PATIENT", Map.of("success", true))
                .andExpect(jsonPath("$.bill.status").value("PAID"));
        // The patient also finished paying in the old tab: the money is recorded, and flagged for a refund.
        call(post("/api/v1/payments/sandbox/" + old), PATIENT, "PATIENT", Map.of("success", true))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM bills WHERE status = 'PAID'", Integer.class));

        String payments = "/api/v1/patients/" + patientId + "/payments";
        call(get(payments), PATIENT, "PATIENT", null).andExpect(status().isForbidden());
        call(get(payments), STRANGER, "PROVIDER", null).andExpect(status().isForbidden());
        call(get(payments), OWNER, "PROVIDER", null).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.txRef == '" + old + "')].needsReview").value(true))
                .andExpect(jsonPath("$[?(@.txRef == '" + old + "')].reviewReason").value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("Paid twice"))))
                .andExpect(jsonPath("$[?(@.txRef == '" + fresh + "')].needsReview").value(false));
        call(post(payments + "/" + fresh + "/refund"), OWNER, "PROVIDER", Map.of("reference", "RF-1")).andExpect(status().isBadRequest());
        call(post(payments + "/" + old + "/refund"), OWNER, "PROVIDER", Map.of("reference", " ")).andExpect(status().isBadRequest());
        call(post(payments + "/" + old + "/refund"), PATIENT, "PATIENT", Map.of("reference", "RF-1")).andExpect(status().isForbidden());
        call(post(payments + "/" + old + "/refund"), OWNER, "PROVIDER", Map.of("reference", "CHAPA-RF-0001", "note", "Paid twice"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"))
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.events[-1].event").value("REFUNDED"));
        assertEquals(List.of("STARTED", "EXPIRED", "SUCCEEDED", "PAID_TWICE", "REFUNDED"), jdbc.queryForList(
                "SELECT e.event FROM payment_events e JOIN payments p ON p.id = e.payment_id WHERE p.tx_ref = ? ORDER BY e.occurred_at",
                String.class, old));
    }

    @Test
    void theScheduledCheckSettlesPaymentsThePatientNeverCameBackFor() throws Exception {
        String id = bill("120");
        String txRef = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", null).andExpect(status().isCreated()), "txRef");
        ((com.MyChart.payments.SandboxGateway) gateway).complete(txRef, true);
        assertFalse(billing.dueForCheck(50).contains(txRef), "too new to chase yet");
        jdbc.update("UPDATE payments SET created_at = ? WHERE tx_ref = ?", java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(600)), txRef);
        assertTrue(billing.dueForCheck(50).contains(txRef));
        billing.reconcile(txRef);
        assertEquals("PAID", jdbc.queryForObject("SELECT status FROM bills WHERE id = CAST(? AS UUID)", String.class, id));
        assertFalse(billing.dueForCheck(50).contains(txRef));
    }

    @Test
    void unsignedWebhooksAreRejected() throws Exception {
        mvc.perform(post("/api/v1/payments/webhook").contentType(MediaType.APPLICATION_JSON)
                .content("{\"tx_ref\":\"MC-ABCDEFGHJKLMNPQRSTUV\",\"status\":\"success\"}")).andExpect(status().isUnauthorized());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM bills WHERE status = 'PAID'", Integer.class));
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.MyChart.payments.PaymentGateway gateway;
    @Autowired private com.MyChart.services.BillingService billing;
    @MockitoBean private JavaMailSender mail;
    private String patientId, base;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"organization_members", "payment_events", "payments", "bills", "lab_result_components", "lab_results", "messages",
                "message_threads", "refill_requests", "medications", "conditions", "allergies", "provider_facility_affiliations",
                "facilities", "access_events", "invitations", "password_reset_tokens", "staff_assignments", "staff_memberships",
                "patient_provider_grants", "appointments", "encounters", "patients", "provider_time_off",
                "provider_availability", "provider_applications", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        provider(OWNER, "Dr. Owner");
        provider(STRANGER, "Dr. Stranger");
        patientId = json(call(post("/api/v1/patients"), OWNER, "PROVIDER",
                Map.of("givenName", "Synthetic", "familyName", "Patient", "dateOfBirth", "1980-01-01"))
                .andExpect(status().isCreated()), "id");
        Account account = accounts.saveAndFlush(new Account(PATIENT, hasher.hash("synthetic record password"), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = CAST(? AS UUID)", account.getId(), patientId);
        base = "/api/v1/patients/" + patientId + "/bills";
        clearInvocations(mail);
    }

    private String bill(String amount) throws Exception {
        return json(call(post(base), OWNER, "PROVIDER", Map.of("description", "Office visit", "serviceDate", LocalDate.now().minusDays(1).toString(),
                "dueDate", LocalDate.now().plusDays(30).toString(), "amountEtb", amount)).andExpect(status().isCreated()), "id");
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String email, String role, Object body) throws Exception {
        request = request.with(user(email).roles(role)).with(csrf());
        if (body != null) request = request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return mvc.perform(request);
    }

    private String json(ResultActions result, String field) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString()).get(field).asText();
    }

    private String json(ResultActions result, String field, String inner) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString()).get(field).get(inner).asText();
    }

    private void provider(String email, String displayName) {
        Account account = accounts.saveAndFlush(new Account(email, hasher.hash("synthetic record password"), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName(displayName);
        provider.setAccount(account);
        providers.saveAndFlush(provider);
    }
}
