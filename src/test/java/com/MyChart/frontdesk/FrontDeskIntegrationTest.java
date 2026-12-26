package com.MyChart.frontdesk;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The hospital front desk registers, books, bills and takes cash, for patients registered at its own hospital only,
 * and never opens the clinical record.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:front-desk-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class FrontDeskIntegrationTest {
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;

    private String run;
    private RequestPostProcessor admin, desk, otherDesk, doctor;
    private String doctorId, orgA, orgB, facilityA;

    @BeforeEach
    void setUp() throws Exception {
        run = UUID.randomUUID().toString().substring(0, 8);
        admin = account("admin-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        desk = account("desk-" + run, AccountRole.STAFF, "STAFF");
        otherDesk = account("other-desk-" + run, AccountRole.STAFF, "STAFF");
        doctor = account("doctor-" + run, AccountRole.PROVIDER, "PROVIDER");
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Synthetic " + run);
        provider.setAccount(accounts.findByEmail("doctor-" + run + "@example.test").orElseThrow());
        doctorId = providers.saveAndFlush(provider).getId().toString();

        JsonNode hospitalA = createFacility("Synthetic General " + run);
        facilityA = hospitalA.get("id").asText();
        orgA = hospitalA.get("organizationId").asText();
        orgB = createFacility("Synthetic Other " + run).get("organizationId").asText();
        mvc.perform(put("/api/v1/admin/facilities/" + facilityA + "/providers/" + doctorId).with(admin).with(csrf()))
                .andExpect(status().is2xxSuccessful());
        addMember(orgA, "desk-" + run, "FRONT_DESK");
        addMember(orgB, "other-desk-" + run, "FRONT_DESK");
    }

    @Test
    void theFrontDeskRegistersBooksBillsAndTakesCashButNeverOpensTheChart() throws Exception {
        mvc.perform(get("/api/v1/front-desk/" + orgA).with(desk))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.doctors[0].id").value(doctorId))
                .andExpect(jsonPath("$.facilities[0].id").value(facilityA));

        // Registered without a doctor yet, as at a card room.
        String patient = postJson("/api/v1/front-desk/" + orgA + "/patients", desk, Map.of("givenName", "Almaz",
                "familyName", "Desk" + run, "dateOfBirth", "1988-04-02", "phoneNumber", "0911" + digits(6),
                "hospitalNumber", "H-" + run), 201).get("id").asText();
        mvc.perform(json(post("/api/v1/front-desk/" + orgA + "/patients"), Map.of("givenName", "Other", "familyName", "Person",
                "dateOfBirth", "1990-01-01", "hospitalNumber", "h-" + run)).with(desk)).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/front-desk/" + orgA + "/patients").param("q", "H-" + run).with(desk))
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].id").value(patient));
        mvc.perform(get("/api/v1/front-desk/" + orgA + "/patients").param("q", "desk" + run).with(desk))
                .andExpect(jsonPath("$[0].hospitalNumber").value("H-" + run));

        // No clinical record, and nothing from another hospital's desk.
        for (String path : new String[] {"", "/conditions", "/medications", "/timeline"}) {
            mvc.perform(get("/api/v1/patients/" + patient + path).with(desk)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/front-desk/" + orgA + "/patients").with(otherDesk)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/front-desk/" + orgB + "/patients/" + patient).with(otherDesk)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/patients/" + patient + "/bills").with(otherDesk)).andExpect(status().isForbidden());

        // Book with the hospital's doctor, who then has the patient.
        mvc.perform(get("/api/v1/patients/" + patient).with(doctor)).andExpect(status().isForbidden());
        LocalDate day = LocalDate.now(ADDIS).plusDays(2);
        mvc.perform(json(put("/api/v1/providers/" + doctorId + "/availability"), Map.of("windows",
                java.util.List.of(Map.of("dayOfWeek", day.getDayOfWeek().name(), "startTime", "09:00", "endTime", "10:00"))))
                .with(doctor)).andExpect(status().isOk());
        JsonNode slots = read(mvc.perform(get("/api/v1/providers/" + doctorId + "/available-slots").param("date", day.toString())
                .with(desk)).andExpect(status().isOk()));
        String appointment = postJson("/api/v1/patients/" + patient + "/appointments", desk,
                Map.of("providerId", doctorId, "startsAt", slots.get(0).get("startsAt").asText()), 201).get("id").asText();
        mvc.perform(get("/api/v1/front-desk/" + orgA + "/schedule").param("date", day.toString()).with(desk))
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].id").value(appointment))
                .andExpect(jsonPath("$[0].hospitalNumber").value("H-" + run));
        mvc.perform(get("/api/v1/patients/" + patient).with(doctor)).andExpect(status().isOk());
        mvc.perform(json(post("/api/v1/patients/" + patient + "/appointments/" + appointment + "/cancel"), Map.of()).with(desk))
                .andExpect(status().isOk());

        // Bill at the hospital and take cash at the counter.
        mvc.perform(get("/api/v1/patients/" + patient + "/bills/facilities").with(desk))
                .andExpect(jsonPath("$[0].id").value(facilityA));
        String bill = postJson("/api/v1/patients/" + patient + "/bills", desk, Map.of("description", "Card and consultation",
                "serviceDate", LocalDate.now(ADDIS).toString(), "dueDate", LocalDate.now(ADDIS).toString(),
                "amountEtb", "350.00", "facilityId", facilityA), 201).get("id").asText();
        String counter = "/api/v1/patients/" + patient + "/bills/" + bill + "/counter-payments";
        mvc.perform(json(post(counter), Map.of("method", "CASH", "amountEtb", "300.00")).with(desk)).andExpect(status().isBadRequest());
        mvc.perform(json(post(counter), Map.of("method", "TELEBIRR", "amountEtb", "350.00")).with(desk)).andExpect(status().isBadRequest());
        mvc.perform(json(post(counter), Map.of("method", "CASH", "amountEtb", "350.00")).with(otherDesk)).andExpect(status().isForbidden());
        JsonNode paid = postJson(counter, desk, Map.of("method", "CASH", "amountEtb", "350.00"), 201);
        assertTrue(paid.get("receipt").asText().matches("MC-\\d{4}-\\d{6}"));
        assertEquals("PAID", paid.get("bill").get("status").asText());
        mvc.perform(json(post(counter), Map.of("method", "CASH", "amountEtb", "350.00")).with(desk)).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/front-desk/" + orgA + "/day-summary").param("date", LocalDate.now(ADDIS).toString()).with(desk))
                .andExpect(jsonPath("$.totalEtb").value(350.00))
                .andExpect(jsonPath("$.totals[0].receivedBy").value("desk-" + run + "@example.test"))
                .andExpect(jsonPath("$.totals[0].method").value("CASH"))
                .andExpect(jsonPath("$.payments[0].receipt", matchesPattern("MC-\\d{4}-\\d{6}")));

        // What the desk did is in the patient's access log, and so is the other hospital's refused attempt.
        Integer logged = jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE patient_id = ? AND outcome = 'ALLOWED' AND action IN "
                + "('FRONT_DESK_PATIENT_REGISTER', 'APPOINTMENT_BOOK', 'BILL_CREATE', 'COUNTER_PAYMENT_RECORD')",
                Integer.class, UUID.fromString(patient));
        assertEquals(4, logged);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE patient_id = ? AND outcome = 'DENIED' "
                + "AND action = 'COUNTER_PAYMENT_RECORD'", Integer.class, UUID.fromString(patient)));
    }

    @Test
    void anotherHospitalLinksAnExistingPatientOnlyWithTheirFaydaNumberAndBirthDate() throws Exception {
        String fayda = "9" + digits(11);
        String patient = postJson("/api/v1/front-desk/" + orgA + "/patients", desk, Map.of("givenName", "Kebede",
                "familyName", "Link" + run, "dateOfBirth", "1975-09-11", "nationalId", fayda), 201).get("id").asText();
        mvc.perform(json(post("/api/v1/front-desk/" + orgB + "/patients"), Map.of("givenName", "Kebede", "familyName", "Again",
                "dateOfBirth", "1975-09-11", "nationalId", fayda)).with(otherDesk)).andExpect(status().isConflict());
        mvc.perform(json(post("/api/v1/front-desk/" + orgB + "/patients/link"), Map.of("nationalId", fayda,
                "dateOfBirth", "1975-09-12")).with(otherDesk)).andExpect(status().isNotFound());
        mvc.perform(json(post("/api/v1/front-desk/" + orgB + "/patients/link"), Map.of("nationalId", "1" + digits(11),
                "dateOfBirth", "1975-09-11")).with(otherDesk)).andExpect(status().isNotFound());
        postJson("/api/v1/front-desk/" + orgB + "/patients/link", otherDesk, Map.of("nationalId", fayda,
                "dateOfBirth", "1975-09-11", "hospitalNumber", "B-" + run), 201);
        mvc.perform(get("/api/v1/front-desk/" + orgB + "/patients/" + patient).with(otherDesk))
                .andExpect(status().isOk()).andExpect(jsonPath("$.patient.hospitalNumber").value("B-" + run))
                .andExpect(jsonPath("$.patient.nationalIdLast4").value(fayda.substring(8)));
        mvc.perform(json(post("/api/v1/front-desk/" + orgB + "/patients/link"), Map.of("nationalId", fayda,
                "dateOfBirth", "1975-09-11")).with(otherDesk)).andExpect(status().isConflict());
        // Doctors, clinicians and patients are not the front desk.
        mvc.perform(get("/api/v1/front-desk/" + orgA + "/patients").with(doctor)).andExpect(status().isForbidden());
    }

    @Test
    void anAdministratorInvitesNewFrontDeskStaffByEmail() throws Exception {
        String invited = "new-desk-" + run + "@example.test";
        postJson("/api/v1/organizations/" + orgA + "/invitations", admin, Map.of("email", invited, "role", "FRONT_DESK"), 201);
        mvc.perform(json(post("/api/v1/organizations/" + orgA + "/invitations"), Map.of("email", invited, "role", "FRONT_DESK"))
                .with(desk)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/organizations/" + orgA + "/invitations").with(admin))
                .andExpect(jsonPath("$[0].email").value(invited));
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeastOnce()).send(sent.capture());
        String text = sent.getAllValues().stream().filter(m -> m.getTo() != null && m.getTo()[0].equals(invited))
                .reduce((a, b) -> b).orElseThrow().getText();
        Matcher token = java.util.regex.Pattern.compile("#staff=([A-Za-z0-9_-]{43})").matcher(text);
        assertTrue(token.find());
        Map<String, String> accept = Map.of("token", token.group(1), "email", invited, "password", "a-long-synthetic-password");
        mvc.perform(json(post("/api/v1/staff-invitations/accept"), Map.of("token", token.group(1),
                "email", "someone-else@example.test", "password", "a-long-synthetic-password"))).andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/staff-invitations/accept"), accept)).andExpect(status().isNoContent());
        mvc.perform(json(post("/api/v1/staff-invitations/accept"), accept)).andExpect(status().isBadRequest());
        assertEquals(AccountRole.STAFF, accounts.findByEmail(invited).orElseThrow().getRole());
        mvc.perform(get("/api/v1/front-desk/" + orgA).with(user(invited).roles("STAFF"))).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM organization_members m JOIN accounts a ON a.id = m.account_id "
                + "WHERE a.email = ? AND m.role = 'FRONT_DESK' AND m.active = TRUE", Integer.class, invited));
    }

    private RequestPostProcessor account(String name, AccountRole role, String springRole) {
        accounts.saveAndFlush(new Account(name + "@example.test", hasher.hash("a-long-synthetic-password"), role));
        return user(name + "@example.test").roles(springRole);
    }

    private JsonNode createFacility(String name) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("name", name, "type", "HOSPITAL", "ownership", "PRIVATE",
                "region", "Addis Ababa", "city", "Addis Ababa"));
        return postJson("/api/v1/admin/facilities", admin, request, 201);
    }

    private void addMember(String organizationId, String name, String role) throws Exception {
        postJson("/api/v1/organizations/" + organizationId + "/members", admin,
                Map.of("email", name + "@example.test", "role", role), 201);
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

    private static String digits(int count) {
        StringBuilder out = new StringBuilder();
        java.util.Random random = new java.util.Random();
        for (int i = 0; i < count; i++) out.append(random.nextInt(10));
        return out.toString();
    }
}
