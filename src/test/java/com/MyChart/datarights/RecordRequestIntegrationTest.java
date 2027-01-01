package com.MyChart.datarights;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Patients ask for corrections (answered by their doctor) or to close their account (answered by MyChart); they can log a download. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:record-request-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class RecordRequestIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private com.MyChart.repositories.PatientRepository patients;
    @MockitoBean private JavaMailSender mail;

    @Test
    void correctionsGoToTheDoctorAndClosingAnAccountToMyChart() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        RequestPostProcessor admin = account("platform-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        RequestPostProcessor doctor = account("doctor-" + run, AccountRole.PROVIDER, "PROVIDER");
        RequestPostProcessor otherDoctor = account("other-" + run, AccountRole.PROVIDER, "PROVIDER");
        RequestPostProcessor abebe = account("abebe-" + run, AccountRole.PATIENT, "PATIENT");
        RequestPostProcessor almaz = account("almaz-" + run, AccountRole.PATIENT, "PATIENT");
        Provider dr = provider("doctor-" + run, "Dr. Rights " + run);
        provider("other-" + run, "Dr. Other " + run);
        String withDoctor = patient("Abebe", "abebe-" + run, dr).toString();
        String noDoctor = patient("Almaz", "almaz-" + run, null).toString();

        // A correction to the patient's primary doctor.
        String base = "/api/v1/patients/" + withDoctor + "/record-requests";
        postJson(base, abebe, Map.of("kind", "CORRECTION", "area", "Feelings", "details", "This is not a real area"), 400);
        postJson(base, abebe, Map.of("kind", "CORRECTION", "area", "Allergies", "details", "short"), 400);
        String correction = postJson(base, abebe, Map.of("kind", "CORRECTION", "area", "Allergies",
                "details", "I am not allergic to peanuts; please remove it."), 201).get("id").asText();
        postJson(base, almaz, Map.of("kind", "CORRECTION", "area", "Allergies", "details", "Not my record at all"), 403);
        assertEquals(1, read(mvc.perform(get("/api/v1/inbox/record-requests").with(doctor))).size());
        assertEquals(0, read(mvc.perform(get("/api/v1/inbox/record-requests").with(otherDoctor))).size());
        String decide = "/api/v1/record-requests/" + correction + "/decision";
        postJson(decide, otherDoctor, Map.of("outcome", "DONE"), 403);
        postJson(decide, admin, Map.of("outcome", "DONE"), 403);
        postJson(decide, doctor, Map.of("outcome", "DECLINED"), 400);
        postJson(decide, doctor, Map.of("outcome", "DONE", "response", "Removed peanuts from your allergies."), 200);
        postJson(decide, doctor, Map.of("outcome", "DONE"), 409);
        JsonNode mine = read(mvc.perform(get(base).with(abebe)).andExpect(status().isOk()));
        assertEquals("DONE", mine.at("/0/status").asText());
        assertEquals("Dr. Rights " + run, mine.at("/0/answeredBy").asText());

        // Without a primary doctor, MyChart's administrators answer; a patient can withdraw an open request.
        String almazBase = "/api/v1/patients/" + noDoctor + "/record-requests";
        String orphan = postJson(almazBase, almaz, Map.of("kind", "CORRECTION", "area", "Personal information",
                "details", "My name is spelled Almaz, not Almas."), 201).get("id").asText();
        assertTrue(read(mvc.perform(get("/api/v1/admin/record-requests").with(admin))).toString().contains(orphan));
        postJson("/api/v1/record-requests/" + orphan + "/decision", doctor, Map.of("outcome", "DONE"), 403);
        String second = postJson(almazBase, almaz, Map.of("kind", "CORRECTION", "area", "Bills",
                "details", "A bill appears twice on my account."), 201).get("id").asText();
        mvc.perform(post(almazBase + "/" + second + "/withdraw").with(csrf()).with(almaz)).andExpect(status().isNoContent());
        mvc.perform(post(almazBase + "/" + second + "/withdraw").with(csrf()).with(almaz)).andExpect(status().isConflict());

        // The patient logs a download of their record; nobody else can for them.
        mvc.perform(post("/api/v1/patients/" + withDoctor + "/record-export").with(csrf()).with(abebe)).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/patients/" + withDoctor + "/record-export").with(csrf()).with(almaz)).andExpect(status().isForbidden());

        // Closing the account: asked once, answered by MyChart; sign-in ends, the record stays.
        String close = postJson(base, abebe, Map.of("kind", "CLOSE_ACCOUNT", "details", "I am moving abroad."), 201).get("id").asText();
        postJson(base, abebe, Map.of("kind", "CLOSE_ACCOUNT"), 409);
        postJson("/api/v1/record-requests/" + close + "/decision", doctor, Map.of("outcome", "DONE"), 403);
        postJson("/api/v1/record-requests/" + close + "/decision", admin, Map.of("outcome", "DONE"), 200);
        assertFalse(accounts.findByEmail("abebe-" + run + "@example.test").orElseThrow().isEnabled());
        assertTrue(patients.findById(UUID.fromString(withDoctor)).orElseThrow().getAccount() == null);
        mvc.perform(get(base).with(abebe)).andExpect(status().isUnauthorized());  // A closed account is signed out of everything.
        mvc.perform(get("/api/v1/patients/" + withDoctor).with(doctor)).andExpect(status().isOk());
    }

    private Provider provider(String name, String display) {
        Provider p = new Provider();
        p.setDisplayName(display);
        p.setAccount(accounts.findByEmail(name + "@example.test").orElseThrow());
        return providers.saveAndFlush(p);
    }

    private UUID patient(String given, String accountName, Provider owner) {
        com.MyChart.models.Patient p = new com.MyChart.models.Patient();
        p.setGivenName(given);
        p.setFamilyName("Rights");
        p.setDateOfBirth(LocalDate.of(1985, 5, 5));
        p.setOwner(owner);
        p.setAccount(accounts.findByEmail(accountName + "@example.test").orElseThrow());
        return patients.saveAndFlush(p).getId();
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
