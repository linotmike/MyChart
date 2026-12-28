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
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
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
