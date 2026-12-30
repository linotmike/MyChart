package com.MyChart.organizations;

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
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A hospital's administrator chooses which approved MyChart doctors work at its facilities. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:organization-doctors-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class OrganizationDoctorsIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;

    @Test
    void aHospitalAdministratorAddsAndRemovesItsDoctors() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        RequestPostProcessor platform = account("platform-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        RequestPostProcessor hospitalAdmin = account("hospital-admin-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor otherAdmin = account("other-admin-" + run, AccountRole.STAFF, "STAFF");
        account("doctor-" + run, AccountRole.PROVIDER, "PROVIDER");
        account("patient-" + run, AccountRole.PATIENT, "PATIENT");
        Provider doctor = new Provider();
        doctor.setDisplayName("Dr. Hospital " + run);
        doctor.setAccount(accounts.findByEmail("doctor-" + run + "@example.test").orElseThrow());
        String doctorId = providers.saveAndFlush(doctor).getId().toString();

        JsonNode hospital = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Synthetic Hospital " + run, "type", "HOSPITAL",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201);
        String org = hospital.get("organizationId").asText();
        String facility = hospital.get("id").asText();
        JsonNode other = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Synthetic Other " + run, "type", "CLINIC",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201);
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "hospital-admin-" + run + "@example.test", "role", "ADMIN"), 201);
        postJson("/api/v1/organizations/" + other.get("organizationId").asText() + "/members", platform,
                Map.of("email", "other-admin-" + run + "@example.test", "role", "ADMIN"), 201);

        String doctors = "/api/v1/organizations/" + org + "/doctors";
        mvc.perform(json(post(doctors), Map.of("email", "patient-" + run + "@example.test", "facilityId", facility)).with(hospitalAdmin))
                .andExpect(status().isNotFound());
        mvc.perform(json(post(doctors), Map.of("email", "doctor-" + run + "@example.test", "facilityId", other.get("id").asText()))
                .with(hospitalAdmin)).andExpect(status().isNotFound());
        mvc.perform(json(post(doctors), Map.of("email", "doctor-" + run + "@example.test", "facilityId", facility)).with(otherAdmin))
                .andExpect(status().isForbidden());
        postJson(doctors, hospitalAdmin, Map.of("email", "DOCTOR-" + run + "@example.test", "facilityId", facility), 201);
        mvc.perform(json(post(doctors), Map.of("email", "doctor-" + run + "@example.test", "facilityId", facility)).with(hospitalAdmin))
                .andExpect(status().isConflict());
        mvc.perform(get(doctors).with(hospitalAdmin)).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(doctorId)).andExpect(jsonPath("$[0].facilities[0].id").value(facility));
        // The front desk can now book with them.
        mvc.perform(get("/api/v1/front-desk/" + org).with(hospitalAdmin)).andExpect(jsonPath("$.doctors[0].id").value(doctorId));
        mvc.perform(get(doctors).with(otherAdmin)).andExpect(status().isForbidden());
        mvc.perform(delete(doctors + "/" + doctorId).param("facilityId", facility).with(csrf()).with(hospitalAdmin))
                .andExpect(status().isNoContent());
        mvc.perform(get(doctors).with(hospitalAdmin)).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void aHospitalInvitesItsOwnDoctorsAndVouchesForTheirLicence() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        RequestPostProcessor platform = account("platform2-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        RequestPostProcessor hospitalAdmin = account("hospital2-admin-" + run, AccountRole.STAFF, "STAFF");
        account("nurse-" + run, AccountRole.STAFF, "STAFF");
        JsonNode hospital = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Synthetic Hospital 2 " + run, "type", "HOSPITAL",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201);
        String org = hospital.get("organizationId").asText();
        String facility = hospital.get("id").asText();
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "hospital2-admin-" + run + "@example.test", "role", "ADMIN"), 201);
        String invite = "/api/v1/organizations/" + org + "/doctor-invitations";

        // A staff account can't become a doctor this way.
        mvc.perform(json(post(invite), Map.of("email", "nurse-" + run + "@example.test", "displayName", "Dr. Nurse",
                "licenseNumber", "L-1", "facilityId", facility)).with(hospitalAdmin)).andExpect(status().isConflict());

        // A brand-new doctor.
        String fresh = "fresh-doctor-" + run + "@example.test";
        postJson(invite, hospitalAdmin, Map.of("email", fresh, "displayName", "Dr. Fresh " + run, "licenseNumber", "L-2", "facilityId", facility), 201);
        acceptLatest(fresh);
        assertEquals(AccountRole.PROVIDER, accounts.findByEmail(fresh).orElseThrow().getRole());
        assertTrue(accounts.findByEmail(fresh).orElseThrow().isEnabled());

        // A doctor whose own application was still waiting is approved by the hospital's invitation.
        String applicant = "applicant-" + run + "@example.test";
        mvc.perform(json(post("/api/v1/onboarding/provider-applications"), Map.of("email", applicant,
                "password", "a-long-synthetic-password", "displayName", "Dr. Applicant " + run))).andExpect(status().is2xxSuccessful());
        assertFalse(accounts.findByEmail(applicant).orElseThrow().isEnabled());
        postJson(invite, hospitalAdmin, Map.of("email", applicant, "displayName", "Dr. Applicant " + run, "licenseNumber", "L-3", "facilityId", facility), 201);
        acceptLatest(applicant);
        assertTrue(accounts.findByEmail(applicant).orElseThrow().isEnabled());
        assertEquals("APPROVED", jdbc.queryForObject("SELECT pa.status FROM provider_applications pa JOIN accounts a ON a.id = pa.account_id "
                + "WHERE a.email = ?", String.class, applicant));

        mvc.perform(get("/api/v1/organizations/" + org + "/doctors").with(hospitalAdmin)).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get("/api/v1/front-desk/" + org).with(hospitalAdmin)).andExpect(jsonPath("$.doctors", hasSize(2)));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM organization_members m JOIN accounts a ON a.id = m.account_id "
                + "WHERE m.organization_id = ? AND m.role = 'CLINICIAN' AND a.role = 'PROVIDER'", Integer.class, UUID.fromString(org)));
    }

    private void acceptLatest(String to) throws Exception {
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeastOnce()).send(sent.capture());
        String text = sent.getAllValues().stream().filter(m -> m.getTo() != null && m.getTo()[0].equals(to)).reduce((a, b) -> b)
                .orElseThrow().getText();
        Matcher token = java.util.regex.Pattern.compile("#staff=([A-Za-z0-9_-]{43})").matcher(text);
        assertTrue(token.find());
        mvc.perform(json(post("/api/v1/staff-invitations/accept"), Map.of("token", token.group(1), "email", to,
                "password", "a-long-synthetic-password"))).andExpect(status().isNoContent());
    }

    private RequestPostProcessor account(String name, AccountRole role, String springRole) {
        accounts.saveAndFlush(new Account(name + "@example.test", hasher.hash("a-long-synthetic-password"), role));
        return user(name + "@example.test").roles(springRole);
    }

    private JsonNode postJson(String path, RequestPostProcessor as, Object body, int expected) throws Exception {
        String response = mvc.perform(json(post(path), body).with(as))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return response.isEmpty() ? mapper.createObjectNode() : mapper.readTree(response);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
    }
}
