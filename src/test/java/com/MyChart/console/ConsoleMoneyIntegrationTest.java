package com.MyChart.console;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.PasswordHasher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Payments, reports, CSV downloads and the cashiers' end-of-day cash count in the hospital console. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:console-money-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ConsoleMoneyIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @MockitoBean private JavaMailSender mail;

    @Test
    void paymentsReportsExportsAndCashClose() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        RequestPostProcessor platform = account("platform-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        RequestPostProcessor admin = account("admin-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor desk = account("desk-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor doctor = account("doctor-" + run, AccountRole.PROVIDER, "PROVIDER");
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Money " + run);
        provider.setAccount(accounts.findByEmail("doctor-" + run + "@example.test").orElseThrow());
        providers.saveAndFlush(provider);

        JsonNode hospital = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Synthetic Money Hospital " + run, "type", "HOSPITAL",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201);
        String org = hospital.get("organizationId").asText();
        String facility = hospital.get("id").asText();
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "admin-" + run + "@example.test", "role", "ADMIN"), 201);
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "desk-" + run + "@example.test", "role", "FRONT_DESK"), 201);
        postJson("/api/v1/organizations/" + org + "/doctors", admin, Map.of("email", "doctor-" + run + "@example.test", "facilityId", facility), 201);

        String patient = postJson("/api/v1/front-desk/" + org + "/patients", desk, Map.of("givenName", "=Abeba",
                "familyName", "Money", "dateOfBirth", "1985-01-01", "hospitalNumber", "M-" + run), 201).get("id").asText();
        postJson("/api/v1/front-desk/" + org + "/queue", desk, Map.of("patientId", patient, "facilityId", facility, "department", "GENERAL_OPD"), 201);
        String entry = postJson("/api/v1/queue/facilities/" + facility + "/call-next", doctor, Map.of(), 200).get("id").asText();
        postJson("/api/v1/queue/" + entry + "/done", doctor, Map.of(), 200);
        String today = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).toString();
        payBill(desk, patient, facility, today, "Consultation", "150.00", "CASH", "");
        payBill(desk, patient, facility, today, "Laboratory", "200.00", "CARD", "POS 4411");

        String base = "/api/v1/organizations/" + org + "/console";
        String range = "?from=" + today + "&to=" + today;
        JsonNode payments = read(mvc.perform(get(base + "/payments" + range).with(admin)).andExpect(status().isOk()));
        assertEquals(350.0, payments.get("totalEtb").asDouble());
        assertEquals(150.0, payments.get("cashEtb").asDouble());
        assertEquals(200.0, payments.get("cardEtb").asDouble());
        assertEquals(2, payments.get("count").asInt());
        assertEquals(2, payments.get("rows").size());
        assertEquals("desk-" + run + "@example.test", payments.at("/byStaff/0/email").asText());
        assertEquals(2, payments.at("/byStaff/0/payments").asInt());
        String deskAccount = payments.at("/byStaff/0/accountId").asText();
        JsonNode cashOnly = read(mvc.perform(get(base + "/payments" + range + "&method=CASH").with(admin)).andExpect(status().isOk()));
        assertEquals(1, cashOnly.get("rows").size());
        assertEquals("CASH", cashOnly.at("/rows/0/method").asText());
        JsonNode byDesk = read(mvc.perform(get(base + "/payments" + range + "&staff=" + deskAccount).with(admin)).andExpect(status().isOk()));
        assertEquals(2, byDesk.get("rows").size());

        String csv = mvc.perform(get(base + "/payments.csv" + range).with(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("\uFEFF\"Date and time\""), csv.substring(0, 40));
        assertTrue(csv.contains("\"150.00\""));
        assertTrue(csv.contains("\"'=Abeba Money\""), "a cell starting with = is not left as a formula");
        assertTrue(csv.contains("\"POS 4411\""));

        JsonNode report = read(mvc.perform(get(base + "/report" + range).with(admin)).andExpect(status().isOk()));
        assertEquals(1, report.get("days").size());
        assertEquals(1, report.at("/totals/checkIns").asInt());
        assertEquals(1, report.at("/totals/seen").asInt());
        assertEquals(1, report.at("/totals/newPatients").asInt());
        assertEquals(350.0, report.at("/totals/collectedEtb").asDouble());
        assertEquals(350.0, report.at("/totals/billedEtb").asDouble());
        assertEquals("GENERAL_OPD", report.at("/departments/0/department").asText());
        String reportCsv = mvc.perform(get(base + "/report.csv" + range).with(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(reportCsv.contains("\"General OPD\""));

        // Bad ranges are refused.
        String yesterday = LocalDate.parse(today).minusDays(1).toString();
        mvc.perform(get(base + "/payments?from=" + today + "&to=" + yesterday).with(admin)).andExpect(status().isBadRequest());
        mvc.perform(get(base + "/report?from=" + LocalDate.parse(today).minusDays(100) + "&to=" + today).with(admin)).andExpect(status().isBadRequest());

        // The cashier closes the day: a difference needs a note; closing twice is refused.
        String close = "/api/v1/front-desk/" + org + "/cash-close";
        JsonNode mine = read(mvc.perform(get(close).with(desk)).andExpect(status().isOk()));
        assertEquals(1, mine.get("cashPayments").asInt());
        assertEquals(150.0, mine.get("cashEtb").asDouble());
        assertTrue(mine.get("close").isNull());
        postJson(close, desk, Map.of("countedEtb", "140.00"), 400);
        JsonNode closed = postJson(close, desk, Map.of("countedEtb", "140.00", "note", "Gave 10 birr change twice"), 201);
        assertEquals(-10.0, closed.get("differenceEtb").asDouble());
        postJson(close, desk, Map.of("countedEtb", "150.00"), 409);
        payBill(desk, patient, facility, today, "Medicine", "30.00", "CASH", "");
        JsonNode withClose = read(mvc.perform(get(base + "/payments" + range).with(admin)).andExpect(status().isOk()));
        assertEquals(1, withClose.get("closes").size());
        assertEquals(-10.0, withClose.at("/closes/0/differenceEtb").asDouble());
        assertEquals(1, withClose.at("/closes/0/cashPaymentsAfterClose").asInt());
        assertEquals(30.0, withClose.at("/closes/0/cashAfterCloseEtb").asDouble());

        // Only the hospital's administrators see the money; doctors don't close cash.
        mvc.perform(get(base + "/payments" + range).with(desk)).andExpect(status().isForbidden());
        mvc.perform(get(base + "/report.csv" + range).with(doctor)).andExpect(status().isForbidden());
        mvc.perform(get(close).with(doctor)).andExpect(status().isForbidden());
    }

    private void payBill(RequestPostProcessor desk, String patient, String facility, String today, String what, String amount,
                         String method, String reference) throws Exception {
        String bill = postJson("/api/v1/patients/" + patient + "/bills", desk, Map.of("description", what, "serviceDate", today,
                "dueDate", today, "amountEtb", amount, "facilityId", facility), 201).get("id").asText();
        postJson("/api/v1/patients/" + patient + "/bills/" + bill + "/counter-payments", desk,
                Map.of("method", method, "amountEtb", amount, "reference", reference), 201);
    }

    private RequestPostProcessor account(String name, AccountRole role, String springRole) {
        accounts.saveAndFlush(new Account(name + "@example.test", hasher.hash("a-long-synthetic-password"), role));
        return user(name + "@example.test").roles(springRole);
    }

    private JsonNode postJson(String path, RequestPostProcessor as, Object body, int expected) throws Exception {
        return read(mvc.perform(json(post(path), body).with(as)).andExpect(status().is(expected)));
    }

    private JsonNode read(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return body.isEmpty() ? mapper.createObjectNode() : mapper.readTree(body);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
    }
}
