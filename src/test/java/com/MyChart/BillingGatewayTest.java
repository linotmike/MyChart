package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.payments.PaymentGateway;
import com.MyChart.payments.PaymentGateway.Checkout;
import com.MyChart.payments.PaymentGateway.GatewayException;
import com.MyChart.payments.PaymentGateway.Outcome;
import com.MyChart.payments.PaymentGateway.Verification;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Year;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Gateway answers that the sandbox cannot produce: a wrong amount, an outage, a signed webhook. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:billing-gateway-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class BillingGatewayTest {
    private static final String OWNER = "owner@example.test", STRANGER = "stranger@example.test", PATIENT = "patient@example.test";
    @MockitoBean private PaymentGateway gateway;

    @BeforeEach
    void gateway() {
        when(gateway.name()).thenReturn("CHAPA");
        when(gateway.start(any())).thenReturn(new Checkout("https://checkout.chapa.co/checkout/payment/abc", false));
    }

    @Test
    void aConfirmationForADifferentAmountDoesNotPayTheBill() throws Exception {
        String id = bill("600");
        String txRef = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", null)
                .andExpect(jsonPath("$.checkoutUrl").value("https://checkout.chapa.co/checkout/payment/abc")), "txRef");
        when(gateway.verify(txRef)).thenReturn(new Verification(Outcome.SUCCESS, new BigDecimal("6.00"), "ETB", txRef, "R1"));
        call(post("/api/v1/payments/" + txRef + "/check"), PATIENT, "PATIENT", null)
                .andExpect(jsonPath("$.status").value("FAILED")).andExpect(jsonPath("$.bill.status").value("DUE"));
    }

    @Test
    void aSignedWebhookOnlyTriggersAVerification() throws Exception {
        String id = bill("600");
        String txRef = json(call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", null), "txRef");
        when(gateway.webhookAuthentic(any(), any(), any())).thenReturn(true);
        when(gateway.verify(txRef)).thenReturn(Verification.pending(txRef));
        String event = "{\"event\":\"charge.success\",\"status\":\"success\",\"tx_ref\":\"" + txRef + "\"}";
        mvc.perform(post("/api/v1/payments/webhook").contentType(MediaType.APPLICATION_JSON).content(event)).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM bills WHERE status = 'PAID'", Integer.class),
                "The webhook's own status claim is ignored");

        when(gateway.verify(txRef)).thenReturn(new Verification(Outcome.SUCCESS, new BigDecimal("600"), "ETB", txRef, "R2"));
        mvc.perform(post("/api/v1/payments/webhook").contentType(MediaType.APPLICATION_JSON).content(event)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/payments/webhook").contentType(MediaType.APPLICATION_JSON).content(event)).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM bills WHERE status = 'PAID'", Integer.class));
        verify(gateway, times(2)).verify(txRef);
    }

    @Test
    void anOutageAnswers503AndLeavesTheBillDue() throws Exception {
        String id = bill("600");
        when(gateway.start(any())).thenThrow(new GatewayException("down"));
        call(post(base + "/" + id + "/payments"), PATIENT, "PATIENT", null).andExpect(status().isServiceUnavailable());
        call(get(base), PATIENT, "PATIENT", null).andExpect(jsonPath("$[0].status").value("DUE"));
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;
    private String patientId, base;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"payment_events", "payments", "bills", "lab_result_components", "lab_results", "messages",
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

    private void provider(String email, String displayName) {
        Account account = accounts.saveAndFlush(new Account(email, hasher.hash("synthetic record password"), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName(displayName);
        provider.setAccount(account);
        providers.saveAndFlush(provider);
    }
}
