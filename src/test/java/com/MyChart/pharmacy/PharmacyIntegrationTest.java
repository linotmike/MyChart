package com.MyChart.pharmacy;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Electronic prescriptions from the chart to a licensed pharmacy, which never sees the record. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pharmacy-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PharmacyIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PatientRepository patients;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;

    private String run;
    private RequestPostProcessor admin, doctor, patient, pharmacist, otherPharmacist, assistant;
    private String patientId, pharmacy, otherPharmacy;

    @BeforeEach
    void setUp() throws Exception {
        run = UUID.randomUUID().toString().substring(0, 8);
        admin = account("admin-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        doctor = account("doctor-" + run, AccountRole.PROVIDER, "PROVIDER");
        patient = account("patient-" + run, AccountRole.PATIENT, "PATIENT");
        pharmacist = account("pharmacist-" + run, AccountRole.STAFF, "STAFF");
        otherPharmacist = account("other-pharmacist-" + run, AccountRole.STAFF, "STAFF");
        assistant = account("assistant-" + run, AccountRole.STAFF, "STAFF");
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Synthetic " + run);
        provider.setAccount(accounts.findByEmail("doctor-" + run + "@example.test").orElseThrow());
        providers.saveAndFlush(provider);

        patientId = postJson("/api/v1/patients", doctor, Map.of("givenName", "Meron", "familyName", "Rx" + run,
                "dateOfBirth", "1984-02-03"), 201).get("id").asString();
        Patient record = patients.findById(UUID.fromString(patientId)).orElseThrow();
        record.setAccount(accounts.findByEmail("patient-" + run + "@example.test").orElseThrow());
        patients.saveAndFlush(record);

        JsonNode made = pharmacyFacility("Synthetic Pharmacy " + run, "EFDA-" + run);
        pharmacy = made.get("id").asString();
        member(made.get("organizationId").asString(), "pharmacist-" + run, "PHARMACIST");
        member(made.get("organizationId").asString(), "assistant-" + run, "ADMIN");
        JsonNode other = pharmacyFacility("Synthetic Other Pharmacy " + run, "EFDA-O-" + run);
        otherPharmacy = other.get("id").asString();
        member(other.get("organizationId").asString(), "other-pharmacist-" + run, "PHARMACIST");
    }

    @Test
    void aPrescriptionGoesToThePatientsPharmacyAndIsDispensedWithThePickupCode() throws Exception {
        String medication = medication("Amoxicillin", 1);
        // Unlicensed or non-pharmacy facilities can't be chosen.
        String clinic = postJson("/api/v1/admin/facilities", admin, Map.of("name", "Synthetic Clinic " + run, "type", "CLINIC",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201).get("id").asString();
        mvc.perform(json(put("/api/v1/patients/" + patientId + "/preferred-pharmacy"), Map.of("pharmacyId", clinic)).with(patient))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/pharmacies").param("q", run).with(patient)).andExpect(jsonPath("$", hasSize(2)));

        mvc.perform(json(put("/api/v1/patients/" + patientId + "/preferred-pharmacy"), Map.of("pharmacyId", pharmacy)).with(patient))
                .andExpect(status().isOk());
        String send = "/api/v1/patients/" + patientId + "/medications/" + medication + "/pharmacy-orders";
        JsonNode sent = postJson(send, doctor, Map.of(), 201);
        String order = sent.get("id").asString();
        assertTrue(sent.get("serialNumber").asString().matches("RX-\\d{4}-\\d{6}"));
        assertEquals(pharmacy, sent.get("pharmacy").get("id").asString());
        mvc.perform(json(post(send), Map.of()).with(patient)).andExpect(status().isConflict());

        // The pharmacy sees the prescription, not the record; another pharmacy sees nothing.
        String queue = "/api/v1/pharmacy/" + pharmacy + "/orders";
        mvc.perform(get(queue).with(pharmacist)).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].medicationName").value("Amoxicillin"))
                .andExpect(jsonPath("$[0].patientDateOfBirth").value("1984-02-03"))
                .andExpect(jsonPath("$[0].pickupCode").value(nullValue()));
        for (String path : new String[] {"", "/medications", "/conditions"}) {
            mvc.perform(get("/api/v1/patients/" + patientId + path).with(pharmacist)).andExpect(status().isForbidden());
        }
        mvc.perform(get(queue).with(otherPharmacist)).andExpect(status().isForbidden());
        mvc.perform(json(post(queue + "/" + order + "/accept"), Map.of("priceEtb", "120.50")).with(otherPharmacist))
                .andExpect(status().isForbidden());
        mvc.perform(json(post("/api/v1/pharmacy/" + otherPharmacy + "/orders/" + order + "/accept"), Map.of("priceEtb", "1"))
                .with(otherPharmacist)).andExpect(status().isNotFound());

        mvc.perform(post(queue + "/" + order + "/ready").with(csrf()).with(pharmacist)).andExpect(status().isConflict());
        postJson(queue + "/" + order + "/accept", assistant, Map.of("priceEtb", "120.50", "note", "Generic brand"), 200);
        postJson(queue + "/" + order + "/ready", assistant, Map.of(), 200);
        JsonNode mine = read(mvc.perform(get("/api/v1/patients/" + patientId + "/pharmacy-orders").with(patient)).andExpect(status().isOk()));
        assertEquals(pharmacy, mine.get("preferredPharmacy").get("id").asString());
        JsonNode ready = mine.get("orders").get(0);
        assertEquals("READY", ready.get("status").asString());
        assertEquals(120.5, ready.get("priceEtb").asDouble());
        // Accepting made a bill from the pharmacy, which the patient can pay in MyChart.
        assertEquals("DUE", ready.get("payment").asString());
        String bill = ready.get("billId").asString();
        mvc.perform(get("/api/v1/patients/" + patientId + "/bills").with(patient))
                .andExpect(jsonPath("$[?(@.id == '" + bill + "')].status").value("DUE"))
                .andExpect(jsonPath("$[?(@.id == '" + bill + "')].amountEtb").value(120.5));
        String code = ready.get("pickupCode").asString();
        assertTrue(code.matches("\\d{6}"));

        // Only the pharmacy's pharmacists and its manager hand it over, and only with the patient's code.
        mvc.perform(json(post(queue + "/" + order + "/dispense"), Map.of("pickupCode", code)).with(doctor)).andExpect(status().isForbidden());
        mvc.perform(json(post(queue + "/" + order + "/dispense"), Map.of("pickupCode", code)).with(otherPharmacist)).andExpect(status().isForbidden());
        String wrong = code.equals("000000") ? "111111" : "000000";
        mvc.perform(json(post(queue + "/" + order + "/dispense"), Map.of("pickupCode", wrong)).with(pharmacist)).andExpect(status().isBadRequest());
        // Unpaid: the counter payment is recorded at hand-over.
        mvc.perform(json(post(queue + "/" + order + "/dispense"), Map.of("pickupCode", code)).with(assistant)).andExpect(status().isBadRequest());
        postJson(queue + "/" + order + "/dispense", assistant, Map.of("pickupCode", code, "paidWith", "CASH"), 200);
        JsonNode handed = read(mvc.perform(get("/api/v1/patients/" + patientId + "/pharmacy-orders").with(patient))).get("orders").get(0);
        assertEquals("PAID", handed.get("payment").asString());
        assertTrue(handed.get("receipt").asString().matches("MC-\\d{4}-\\d{6}"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE bill_id = ? AND gateway = 'counter' AND status = 'SUCCEEDED'",
                Integer.class, UUID.fromString(bill)));
        mvc.perform(get(queue).with(pharmacist)).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get(queue).param("closed", "true").with(pharmacist)).andExpect(jsonPath("$[0].status").value("DISPENSED"));

        // A repeat uses one refill; with none left it can't be sent.
        JsonNode repeat = postJson(send, patient, Map.of("pharmacyId", otherPharmacy), 201);
        assertTrue(repeat.get("refill").asBoolean());
        String otherQueue = "/api/v1/pharmacy/" + otherPharmacy + "/orders/" + repeat.get("id").asString();
        postJson(otherQueue + "/accept", otherPharmacist, Map.of("priceEtb", "100"), 200);
        postJson(otherQueue + "/ready", otherPharmacist, Map.of(), 200);
        String code2 = read(mvc.perform(get("/api/v1/patients/" + patientId + "/pharmacy-orders").with(patient)))
                .get("orders").get(0).get("pickupCode").asString();
        postJson(otherQueue + "/dispense", otherPharmacist, Map.of("pickupCode", code2, "paidWith", "CARD", "reference", "SLIP-1"), 200);
        assertEquals(0, jdbc.queryForObject("SELECT refills_left FROM medications WHERE id = ?", Integer.class, UUID.fromString(medication)));
        mvc.perform(json(post(send), Map.of()).with(patient)).andExpect(status().isConflict());

        // Everything is in the patient's access log.
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE patient_id = ? AND action = 'PHARMACY_ORDER_DISPENSE' "
                + "AND outcome = 'ALLOWED' AND resource_id = ?", Integer.class, UUID.fromString(patientId), UUID.fromString(order)));
    }

    @Test
    void declinedOrCancelledPrescriptionsCanGoElsewhereAndControlledMedicinesCannotBeSent() throws Exception {
        String medication = medication("Metformin", 0);
        String send = "/api/v1/patients/" + patientId + "/medications/" + medication + "/pharmacy-orders";
        mvc.perform(json(post(send), Map.of()).with(patient)).andExpect(status().isBadRequest());
        String order = postJson(send, patient, Map.of("pharmacyId", pharmacy), 201).get("id").asString();
        postJson("/api/v1/pharmacy/" + pharmacy + "/orders/" + order + "/accept", pharmacist, Map.of("priceEtb", "40"), 200);
        postJson("/api/v1/pharmacy/" + pharmacy + "/orders/" + order + "/decline", pharmacist, Map.of("reason", "Out of stock"), 200);
        mvc.perform(get("/api/v1/patients/" + patientId + "/pharmacy-orders").with(patient))
                .andExpect(jsonPath("$.orders[0].status").value("DECLINED"))
                .andExpect(jsonPath("$.orders[0].payment").value("VOID"))
                .andExpect(jsonPath("$.orders[0].pharmacyNote").value("Out of stock"));
        String second = postJson(send, patient, Map.of("pharmacyId", otherPharmacy), 201).get("id").asString();
        postJson("/api/v1/pharmacy/" + otherPharmacy + "/orders/" + second + "/accept", otherPharmacist, Map.of("priceEtb", "55"), 200);
        JsonNode cancelled = postJson("/api/v1/patients/" + patientId + "/pharmacy-orders/" + second + "/cancel", patient, Map.of(), 200);
        assertEquals("VOID", cancelled.get("payment").asString());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM bills WHERE patient_id = ? AND status = 'DUE'", Integer.class,
                UUID.fromString(patientId)));
        postJson(send, doctor, Map.of("pharmacyId", pharmacy), 201);

        String tramadol = medication("Tramadol 50 mg", 0);
        mvc.perform(json(post("/api/v1/patients/" + patientId + "/medications/" + tramadol + "/pharmacy-orders"),
                Map.of("pharmacyId", pharmacy)).with(doctor)).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/patients/" + patientId + "/pharmacy-orders").with(pharmacist)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/pharmacy").with(pharmacist)).andExpect(jsonPath("$[0].id").value(pharmacy));
        mvc.perform(get("/api/v1/pharmacy/" + pharmacy + "/orders").with(doctor)).andExpect(status().isForbidden());
    }

    private String medication(String name, int refills) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", name, "dose", "500 mg", "instructions", "Twice daily",
                "startedOn", "2026-12-01", "refills", refills));
        return postJson("/api/v1/patients/" + patientId + "/medications", doctor, body, 201).get("id").asString();
    }

    private JsonNode pharmacyFacility(String name, String licence) throws Exception {
        return postJson("/api/v1/admin/facilities", admin, Map.of("name", name, "type", "PHARMACY", "ownership", "PRIVATE",
                "region", "Addis Ababa", "city", "Addis Ababa", "licenseNumber", licence), 201);
    }

    private void member(String organization, String name, String role) throws Exception {
        postJson("/api/v1/organizations/" + organization + "/members", admin, Map.of("email", name + "@example.test", "role", role), 201);
    }

    private RequestPostProcessor account(String name, AccountRole role, String springRole) {
        accounts.saveAndFlush(new Account(name + "@example.test", hasher.hash("a-long-synthetic-password"), role));
        return user(name + "@example.test").roles(springRole);
    }

    private JsonNode postJson(String path, RequestPostProcessor as, Object body, int expected) throws Exception {
        return read(mvc.perform(json(post(path), body).with(as)).andExpect(status().is(expected)));
    }

    private JsonNode read(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return body.isEmpty() ? mapper.createObjectNode() : mapper.readTree(body);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
    }
}
