package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.HashMap;
import java.util.Map;

import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Organizations manage only themselves: their members and their own facilities' contact details. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:organizations-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class OrganizationIntegrationTest {
    private static final RequestPostProcessor ADMIN = user("admin@example.test").roles("PLATFORM_ADMIN");
    private static final RequestPostProcessor ALEM = user("alem@example.test").roles("STAFF");
    private static final RequestPostProcessor BETHEL = user("bethel@example.test").roles("STAFF");
    private static final RequestPostProcessor DOCTOR = user("doctor@example.test").roles("PROVIDER");
    private static final RequestPostProcessor PATIENT = user("patient@example.test").roles("PATIENT");

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;

    @BeforeEach
    void setUp() {
        for (String table : new String[] {"organization_members", "provider_facility_affiliations", "facilities",
                "organizations", "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        accounts.saveAndFlush(new Account("admin@example.test", "x", AccountRole.PLATFORM_ADMIN));
        accounts.saveAndFlush(new Account("alem@example.test", "x", AccountRole.STAFF));
        accounts.saveAndFlush(new Account("bethel@example.test", "x", AccountRole.STAFF));
        accounts.saveAndFlush(new Account("patient@example.test", "x", AccountRole.PATIENT));
        Account doctor = accounts.saveAndFlush(new Account("doctor@example.test", "x", AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Synthetic");
        provider.setAccount(doctor);
        providers.saveAndFlush(provider);
    }

    @Test
    void aNewFacilityGetsItsOwnOrganizationUnlessOneIsNamed() throws Exception {
        JsonNode hospital = createFacility("Synthetic General Hospital", "HOSPITAL", null);
        String group = hospital.get("organizationId").asText();
        mvc.perform(get("/api/v1/admin/organizations").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", contains("Synthetic General Hospital")))
                .andExpect(jsonPath("$[0].kind").value("HOSPITAL"))
                .andExpect(jsonPath("$[0].facilityCount").value(1));

        JsonNode branch = createFacility("Synthetic General Hospital, Bole Branch", "CLINIC", group);
        mvc.perform(get("/api/v1/organizations/" + group).with(ADMIN))
                .andExpect(jsonPath("$.facilities[*].id", containsInAnyOrder(hospital.get("id").asText(),
                        branch.get("id").asText())));

        Map<String, Object> unknown = facility("Lost Clinic", "CLINIC");
        unknown.put("organizationId", "00000000-0000-0000-0000-000000000000");
        mvc.perform(json(post("/api/v1/admin/facilities"), unknown).with(ADMIN)).andExpect(status().isBadRequest());
    }

    @Test
    void onlyPlatformAdminsCreateOrganizationsAndMoveFacilities() throws Exception {
        String org = createOrganization("Synthetic Health Group");
        String facility = createFacility("Synthetic Clinic", "CLINIC", null).get("id").asText();
        addMember(org, "alem@example.test", "ADMIN", ADMIN);

        mvc.perform(json(post("/api/v1/admin/organizations"), Map.of("name", "Mine", "kind", "CLINIC")).with(ALEM))
                .andExpect(status().isForbidden());
        mvc.perform(json(put("/api/v1/admin/facilities/" + facility + "/organization"), Map.of("organizationId", org))
                .with(ALEM)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/organizations").with(DOCTOR)).andExpect(status().isForbidden());

        mvc.perform(json(put("/api/v1/admin/facilities/" + facility + "/organization"), Map.of("organizationId", org))
                .with(ADMIN)).andExpect(status().isOk()).andExpect(jsonPath("$.organizationId").value(org));
        mvc.perform(get("/api/v1/organizations/" + org).with(ALEM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facilities[*].name", contains("Synthetic Clinic")));
    }

    @Test
    void anAdministratorCannotReachAnotherOrganization() throws Exception {
        String a = createOrganization("Synthetic Group A");
        String b = createOrganization("Synthetic Group B");
        String facilityB = createFacility("Synthetic Clinic B", "CLINIC", b).get("id").asText();
        addMember(a, "alem@example.test", "ADMIN", ADMIN);
        String bethelInB = addMember(b, "bethel@example.test", "ADMIN", ADMIN);

        mvc.perform(get("/api/v1/organizations/" + b).with(ALEM)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/organizations/" + b + "/members").with(ALEM)).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/v1/organizations/" + b + "/members"),
                Map.of("email", "doctor@example.test", "role", "CLINICIAN")).with(ALEM)).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/organizations/" + b + "/members/" + bethelInB).with(ALEM).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(json(put("/api/v1/organizations/" + b + "/facilities/" + facilityB + "/contact"),
                Map.of("phone", "+251 11 000 0000")).with(ALEM)).andExpect(status().isForbidden());
        // Naming B's facility under A's address does not reach it either.
        mvc.perform(json(put("/api/v1/organizations/" + a + "/facilities/" + facilityB + "/contact"),
                Map.of("phone", "+251 11 000 0000")).with(ALEM)).andExpect(status().isNotFound());
        mvc.perform(json(put("/api/v1/organizations/" + a + "/members/" + bethelInB), Map.of("role", "BILLING"))
                .with(ALEM)).andExpect(status().isNotFound());

        // Patients and ordinary members have no organization powers.
        mvc.perform(get("/api/v1/organizations/" + a).with(PATIENT)).andExpect(status().isForbidden());
        addMember(a, "doctor@example.test", "CLINICIAN", ALEM);
        mvc.perform(get("/api/v1/organizations/" + a + "/members").with(DOCTOR)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/organizations/mine").with(DOCTOR))
                .andExpect(jsonPath("$[*].organizationName", contains("Synthetic Group A")))
                .andExpect(jsonPath("$[0].role").value("CLINICIAN"));
    }

    @Test
    void administratorsManageTheirMembersAndKeepAtLeastOneAdministrator() throws Exception {
        String org = createOrganization("Synthetic Health Group");
        String facility = createFacility("Synthetic Clinic", "CLINIC", org).get("id").asText();
        String alem = addMember(org, "alem@example.test", "ADMIN", ADMIN);

        mvc.perform(json(post("/api/v1/organizations/" + org + "/members"),
                Map.of("email", "patient@example.test", "role", "CLINICIAN")).with(ALEM)).andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/organizations/" + org + "/members"),
                Map.of("email", "nobody@example.test", "role", "CLINICIAN")).with(ALEM)).andExpect(status().isBadRequest());
        String doctor = addMember(org, " Doctor@Example.test ", "CLINICIAN", ALEM);
        mvc.perform(json(post("/api/v1/organizations/" + org + "/members"),
                Map.of("email", "doctor@example.test", "role", "BILLING")).with(ALEM)).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/organizations/" + org + "/members").with(ALEM))
                .andExpect(jsonPath("$[*].email", contains("alem@example.test", "doctor@example.test")))
                .andExpect(jsonPath("$[1].name").value("Dr. Synthetic"));

        // The only administrator can neither step down nor be removed.
        mvc.perform(json(put("/api/v1/organizations/" + org + "/members/" + alem), Map.of("role", "CLINICIAN"))
                .with(ALEM)).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/organizations/" + org + "/members/" + alem).with(ALEM).with(csrf()))
                .andExpect(status().isConflict());

        // A doctor is a doctor here, or also an administrator; never front desk or billing.
        mvc.perform(json(put("/api/v1/organizations/" + org + "/members/" + doctor), Map.of("role", "BILLING"))
                .with(ALEM)).andExpect(status().isBadRequest());
        mvc.perform(json(put("/api/v1/organizations/" + org + "/members/" + doctor), Map.of("role", "ADMIN"))
                .with(ALEM)).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"));
        // With two administrators, neither can change or remove their own membership: the other one does.
        mvc.perform(json(put("/api/v1/organizations/" + org + "/members/" + alem), Map.of("role", "FRONT_DESK"))
                .with(ALEM)).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/organizations/" + org + "/members/" + alem).with(ALEM).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/organizations/" + org + "/members/" + doctor).with(DOCTOR).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/organizations/" + org + "/members/" + alem).with(DOCTOR).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/organizations/" + org).with(ALEM)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/organizations/mine").with(ALEM)).andExpect(jsonPath("$").isEmpty());

        // Added again, the same membership comes back with the new role.
        String again = addMember(org, "alem@example.test", "FRONT_DESK", DOCTOR);
        assertEquals(alem, again);

        mvc.perform(json(put("/api/v1/organizations/" + org + "/facilities/" + facility + "/contact"),
                        Map.of("phone", "+251 11 555 0100", "subCity", "Bole", "addressLine", "Synthetic Road 1"))
                        .with(DOCTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("+251 11 555 0100"))
                .andExpect(jsonPath("$.name").value("Synthetic Clinic"));
        mvc.perform(json(put("/api/v1/organizations/" + org + "/facilities/" + facility + "/contact"),
                Map.of("phone", "call me")).with(DOCTOR)).andExpect(status().isBadRequest());
    }

    @Test
    void administratorsLosePowersWhenTheOrganizationIsSuspendedOrTheirAccountDisabled() throws Exception {
        String org = createOrganization("Synthetic Health Group");
        addMember(org, "alem@example.test", "ADMIN", ADMIN);
        addMember(org, "bethel@example.test", "ADMIN", ADMIN);

        mvc.perform(post("/api/v1/admin/organizations/" + org + "/suspend").with(ADMIN).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUSPENDED"));
        mvc.perform(get("/api/v1/organizations/" + org).with(ALEM)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/organizations/mine").with(ALEM)).andExpect(jsonPath("$").isEmpty());
        mvc.perform(post("/api/v1/admin/organizations/" + org + "/activate").with(ADMIN).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/organizations/" + org).with(ALEM)).andExpect(status().isOk());

        jdbc.update("UPDATE accounts SET enabled = false WHERE email = 'bethel@example.test'");
        mvc.perform(get("/api/v1/organizations/" + org + "/members").with(ALEM))
                .andExpect(jsonPath("$[1].accountEnabled").value(false));
    }

    private String createOrganization(String name) throws Exception {
        String body = mvc.perform(json(post("/api/v1/admin/organizations"), Map.of("name", name, "kind", "HEALTH_SYSTEM"))
                        .with(ADMIN))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("id").asText();
    }

    private JsonNode createFacility(String name, String type, String organizationId) throws Exception {
        Map<String, Object> request = facility(name, type);
        if (organizationId != null) request.put("organizationId", organizationId);
        String body = mvc.perform(json(post("/api/v1/admin/facilities"), request).with(ADMIN))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    private String addMember(String organizationId, String email, String role, RequestPostProcessor as) throws Exception {
        String body = mvc.perform(json(post("/api/v1/organizations/" + organizationId + "/members"),
                        Map.of("email", email, "role", role)).with(as))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("id").asText();
    }

    private static Map<String, Object> facility(String name, String type) {
        Map<String, Object> request = new HashMap<>();
        request.put("name", name);
        request.put("type", type);
        request.put("ownership", "PRIVATE");
        request.put("region", "Addis Ababa");
        request.put("city", "Addis Ababa");
        return request;
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
    }
}
