package com.MyChart.settings;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A hospital's administrators keep its departments, hospital numbers, receipt header, hours and price list; the front desk uses them. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:settings-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class HospitalSettingsIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @MockitoBean private JavaMailSender mail;

    @Test
    void administratorsKeepTheSettingsAndTheFrontDeskUsesThem() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        RequestPostProcessor platform = account("platform-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        RequestPostProcessor admin = account("admin-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor desk = account("desk-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor otherAdmin = account("other-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor doctor = account("doctor-" + run, AccountRole.PROVIDER, "PROVIDER");
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Settings " + run);
        provider.setAccount(accounts.findByEmail("doctor-" + run + "@example.test").orElseThrow());
        providers.saveAndFlush(provider);

        JsonNode hospital = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Bole Family Hospital " + run, "type", "HOSPITAL",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201);
        String org = hospital.get("organizationId").asString();
        String facility = hospital.get("id").asString();
        String otherOrg = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Other Clinic " + run, "type", "CLINIC",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201).get("organizationId").asString();
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "admin-" + run + "@example.test", "role", "ADMIN"), 201);
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "desk-" + run + "@example.test", "role", "FRONT_DESK"), 201);
        postJson("/api/v1/organizations/" + otherOrg + "/members", platform, Map.of("email", "other-" + run + "@example.test", "role", "ADMIN"), 201);
        postJson("/api/v1/organizations/" + org + "/doctors", admin, Map.of("email", "doctor-" + run + "@example.test", "facilityId", facility), 201);

        String settings = "/api/v1/organizations/" + org + "/settings";
        JsonNode defaults = read(mvc.perform(get(settings).with(admin)).andExpect(status().isOk()));
        assertEquals(10, defaults.get("departments").size());
        assertFalse(defaults.get("autoNumber").asBoolean());
        assertTrue(defaults.get("numberPrefix").asString().startsWith("BFH"), defaults.get("numberPrefix").asString());
        assertEquals("Bole Family Hospital " + run, defaults.at("/receipt/name").asString());
        assertTrue(defaults.get("openingHours").isNull());

        List<Map<String, Object>> week = new ArrayList<>();
        for (int i = 0; i < 5; i++) week.add(Map.of("open", true, "opens", "08:00", "closes", "17:00"));
        week.add(Map.of("open", true, "opens", "08:00", "closes", "12:00"));
        week.add(Map.of("open", false));
        Map<String, Object> update = new HashMap<>(Map.of("departments", List.of("GENERAL_OPD", "PEDIATRICS"), "autoNumber", true,
                "numberPrefix", "bfh-", "nextNumber", 41, "receiptName", "Bole Family Hospital", "receiptAddress", "Africa Avenue, Bole",
                "receiptTin", "0012345678", "receiptFooter", "Thank you", "openingHours", week));
        JsonNode saved = read(mvc.perform(json(put(settings), update).with(admin)).andExpect(status().isOk()));
        assertEquals(2, saved.get("departments").size());
        assertEquals("BFH-", saved.get("numberPrefix").asString());
        assertEquals("BFH-000041", saved.get("nextHospitalNumber").asString());
        assertEquals("08:00", saved.at("/openingHours/0/opens").asString());
        assertFalse(saved.at("/openingHours/6/open").asBoolean());

        // Bad values are refused with a reason.
        for (Map.Entry<String, Object> bad : List.<Map.Entry<String, Object>>of(Map.<String, Object>entry("receiptTin", "123"), Map.<String, Object>entry("numberPrefix", "B F H"),
                Map.<String, Object>entry("departments", List.of()), Map.<String, Object>entry("nextNumber", 0))) {
            Map<String, Object> wrong = new HashMap<>(update);
            wrong.put(bad.getKey(), bad.getValue());
            mvc.perform(json(put(settings), wrong).with(admin)).andExpect(status().isBadRequest());
        }
        List<Map<String, Object>> backwards = new ArrayList<>(week);
        backwards.set(0, Map.of("open", true, "opens", "17:00", "closes", "08:00"));
        Map<String, Object> wrongHours = new HashMap<>(update);
        wrongHours.put("openingHours", backwards);
        mvc.perform(json(put(settings), wrongHours).with(admin)).andExpect(status().isBadRequest());

        // Automatic hospital numbers, skipping one already taken by hand.
        String deskBase = "/api/v1/front-desk/" + org;
        assertEquals("BFH-000041", register(desk, deskBase, "Abebe", null).get("hospitalNumber").asString());
        assertEquals("BFH-000042", register(desk, deskBase, "Almaz", null).get("hospitalNumber").asString());
        assertEquals("BFH-000043", register(desk, deskBase, "Selam", "BFH-000043").get("hospitalNumber").asString());
        String yonas = register(desk, deskBase, "Yonas", null).get("id").asString();
        assertEquals("BFH-000044", read(mvc.perform(get(deskBase + "/patients/" + yonas).with(desk))).at("/patient/hospitalNumber").asString());

        // The price list: administrators keep it; the front desk sees it with the desk.
        String prices = settings + "/prices";
        postJson(prices, admin, Map.of("name", "Card fee", "amountEtb", "50"), 201);
        String consult = postJson(prices, admin, Map.of("name", "Consultation, general OPD", "amountEtb", "150.00", "department", "GENERAL_OPD"), 201)
                .get("id").asString();
        postJson(prices, admin, Map.of("name", "card FEE", "amountEtb", "60"), 409);
        postJson(prices, admin, Map.of("name", "Free", "amountEtb", "0"), 400);
        postJson(prices, desk, Map.of("name", "Cheap", "amountEtb", "1"), 403);
        mvc.perform(json(put(prices + "/" + consult), Map.of("name", "Consultation, general OPD", "amountEtb", "175", "department", "GENERAL_OPD"))
                .with(admin)).andExpect(status().isOk());
        JsonNode deskView = read(mvc.perform(get(deskBase).with(desk)).andExpect(status().isOk()));
        assertEquals(2, deskView.at("/settings/departments").size());
        assertEquals(2, deskView.at("/settings/prices").size());
        assertEquals(175.0, deskView.at("/settings/prices/1/amountEtb").asDouble());
        assertEquals("0012345678", deskView.at("/settings/receipt/tin").asString());
        mvc.perform(delete(prices + "/" + consult).with(csrf()).with(admin)).andExpect(status().isNoContent());
        assertEquals(1, read(mvc.perform(get(settings).with(desk))).get("prices").size());

        // Check-in only to departments the hospital runs.
        postJson(deskBase + "/queue", desk, Map.of("patientId", yonas, "facilityId", facility, "department", "SURGERY"), 400);
        postJson(deskBase + "/queue", desk, Map.of("patientId", yonas, "facilityId", facility, "department", "PEDIATRICS"), 201);

        // Only this hospital's administrators change settings; the front desk reads them; others see nothing.
        mvc.perform(json(put(settings), update).with(desk)).andExpect(status().isForbidden());
        for (RequestPostProcessor outsider : new RequestPostProcessor[] {doctor, otherAdmin}) {
            mvc.perform(get(settings).with(outsider)).andExpect(status().isForbidden());
            mvc.perform(json(put(settings), update).with(outsider)).andExpect(status().isForbidden());
        }
    }

    private JsonNode register(RequestPostProcessor desk, String deskBase, String name, String number) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("givenName", name, "familyName", "Settings", "dateOfBirth", "1990-02-02"));
        if (number != null) body.put("hospitalNumber", number);
        return postJson(deskBase + "/patients", desk, body, 201);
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
