package com.MyChart.queue;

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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Walk-ins checked in at the front desk and called in by any doctor who works there. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:queue-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class QueueIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @MockitoBean private JavaMailSender mail;

    @Test
    void walkInsGetNumbersAndAnyDoctorWhoWorksThereCallsTheNext() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        RequestPostProcessor admin = account("admin-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        RequestPostProcessor desk = account("desk-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor doctorA = doctor("a-" + run), doctorB = doctor("b-" + run), elsewhere = doctor("c-" + run);
        JsonNode hospital = postJson("/api/v1/admin/facilities", admin, Map.of("name", "Synthetic Hospital " + run, "type", "HOSPITAL",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201);
        String org = hospital.get("organizationId").asString();
        String facility = hospital.get("id").asString();
        String other = postJson("/api/v1/admin/facilities", admin, Map.of("name", "Synthetic Clinic " + run, "type", "CLINIC",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201).get("id").asString();
        postJson("/api/v1/organizations/" + org + "/members", admin, Map.of("email", "desk-" + run + "@example.test", "role", "FRONT_DESK"), 201);
        String a = providerId("a-" + run), b = providerId("b-" + run), c = providerId("c-" + run);
        for (String doctor : new String[] {a, b}) {
            mvc.perform(put("/api/v1/admin/facilities/" + facility + "/providers/" + doctor).with(admin).with(csrf())).andExpect(status().is2xxSuccessful());
        }
        mvc.perform(put("/api/v1/admin/facilities/" + other + "/providers/" + c).with(admin).with(csrf())).andExpect(status().is2xxSuccessful());

        String desk1 = "/api/v1/front-desk/" + org;
        String p1 = register(desk, desk1, "Abel"), p2 = register(desk, desk1, "Bontu"), p3 = register(desk, desk1, "Chaltu");
        JsonNode first = postJson(desk1 + "/queue", desk, checkIn(p1, facility, null), 201);
        assertEquals(1, first.get("number").asInt());
        mvc.perform(json(post(desk1 + "/queue"), checkIn(p1, facility, null)).with(desk)).andExpect(status().isConflict());
        mvc.perform(json(post(desk1 + "/queue"), checkIn(p2, facility, c)).with(desk)).andExpect(status().isBadRequest());
        assertEquals(2, postJson(desk1 + "/queue", desk, checkIn(p2, facility, b), 201).get("number").asInt());
        String third = postJson(desk1 + "/queue", desk, checkIn(p3, facility, null), 201).get("id").asString();
        mvc.perform(get(desk1 + "/queue").param("facilityId", facility).with(desk))
                .andExpect(jsonPath("$.length()").value(3)).andExpect(jsonPath("$[1].requestedDoctorId").value(b));

        // Doctor A calls the next patient who asked for them or for anyone, and then has the record.
        mvc.perform(get("/api/v1/patients/" + p1).with(doctorA)).andExpect(status().isForbidden());
        String next = "/api/v1/queue/facilities/" + facility + "/call-next";
        JsonNode called = postJson(next, doctorA, Map.of(), 200);
        assertEquals(p1, called.get("patientId").asString());
        assertEquals("WITH_DOCTOR", called.get("status").asString());
        mvc.perform(get("/api/v1/patients/" + p1).with(doctorA)).andExpect(status().isOk());
        // Bontu asked for doctor B, so doctor A gets Chaltu next.
        assertEquals(p3, postJson(next, doctorA, Map.of(), 200).get("patientId").asString());
        assertEquals(p2, postJson(next, doctorB, Map.of(), 200).get("patientId").asString());
        mvc.perform(post(next).with(doctorA).with(csrf())).andExpect(status().isConflict());

        // A doctor from elsewhere can't call here; only the doctor seeing a patient finishes the visit.
        mvc.perform(post("/api/v1/queue/facilities/" + facility + "/call-next").with(elsewhere).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/queue/" + first.get("id").asString() + "/done").with(doctorB).with(csrf())).andExpect(status().isConflict());
        assertEquals("DONE", postJson("/api/v1/queue/" + first.get("id").asString() + "/done", doctorA, Map.of(), 200).get("status").asString());
        assertEquals("WAITING", postJson("/api/v1/queue/" + third + "/return", doctorA, Map.of(), 200).get("status").asString());
        assertEquals("LEFT", postJson(desk1 + "/queue/" + third + "/left", desk, Map.of(), 200).get("status").asString());

        mvc.perform(get("/api/v1/queue").with(doctorA)).andExpect(jsonPath("$[0].facilityId").value(facility))
                .andExpect(jsonPath("$[0].entries.length()").value(3));
        mvc.perform(get("/api/v1/queue").with(desk)).andExpect(status().isForbidden());
        // The front desk still never opens the record.
        mvc.perform(get("/api/v1/patients/" + p1 + "/conditions").with(desk)).andExpect(status().isForbidden());
    }

    private Map<String, Object> checkIn(String patient, String facility, String doctor) {
        Map<String, Object> body = new HashMap<>(Map.of("patientId", patient, "facilityId", facility, "department", "GENERAL_OPD",
                "reason", "Cough"));
        if (doctor != null) body.put("doctorId", doctor);
        return body;
    }

    private String register(RequestPostProcessor desk, String path, String name) throws Exception {
        return postJson(path + "/patients", desk, Map.of("givenName", name, "familyName", "Queue",
                "dateOfBirth", "1990-01-01"), 201).get("id").asString();
    }

    private RequestPostProcessor doctor(String name) {
        RequestPostProcessor login = account("doctor-" + name, AccountRole.PROVIDER, "PROVIDER");
        Provider provider = new Provider();
        provider.setDisplayName("Dr. " + name);
        provider.setAccount(accounts.findByEmail("doctor-" + name + "@example.test").orElseThrow());
        providers.saveAndFlush(provider);
        return login;
    }

    private String providerId(String name) {
        return providers.findByAccount_Email("doctor-" + name + "@example.test").orElseThrow().getId().toString();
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
