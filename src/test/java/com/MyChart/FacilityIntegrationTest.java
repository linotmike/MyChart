package com.MyChart;

import com.MyChart.models.Provider;
import com.MyChart.repositories.ProviderRepository;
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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:facilities-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class FacilityIntegrationTest {
    private static final RequestPostProcessor ADMIN = user("admin@example.test").roles("PLATFORM_ADMIN");
    private static final RequestPostProcessor PROVIDER = user("provider@example.test").roles("PROVIDER");
    private static final RequestPostProcessor PATIENT = user("patient@example.test").roles("PATIENT");
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private ProviderRepository providers;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private JavaMailSender mail;

    @BeforeEach
    void setUp() {
        for (String table : new String[] {"provider_facility_affiliations", "facilities", "access_events",
                "invitations", "staff_assignments", "staff_memberships", "patient_provider_grants", "appointments",
                "encounters", "patients", "provider_time_off", "provider_availability", "provider_applications",
                "providers", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @Test
    void onlyPlatformAdminsManageFacilitiesAndLicenseNumbersAreUnique() throws Exception {
        mvc.perform(json(post("/api/v1/admin/facilities"), facility("Synthetic Clinic", "CLINIC", "Addis Ababa", "LIC-1")))
                .andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/v1/admin/facilities"), facility("Synthetic Clinic", "CLINIC", "Addis Ababa", "LIC-1"))
                        .with(PROVIDER))
                .andExpect(status().isForbidden());
        String id = create("Synthetic Clinic", "CLINIC", "Addis Ababa", "LIC-1");

        mvc.perform(json(post("/api/v1/admin/facilities"), facility("Another Clinic", "CLINIC", "Adama", "lic-1"))
                        .with(ADMIN))
                .andExpect(status().isConflict());
        Map<String, Object> badPhone = facility("Bad Phone Clinic", "CLINIC", "Adama", null);
        badPhone.put("phone", "call me");
        mvc.perform(json(post("/api/v1/admin/facilities"), badPhone).with(ADMIN)).andExpect(status().isBadRequest());

        Map<String, Object> renamed = facility("Synthetic Specialty Clinic", "CLINIC", "Addis Ababa", "LIC-1");
        renamed.put("subCity", "Bole");
        mvc.perform(json(put("/api/v1/admin/facilities/" + id), renamed).with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Synthetic Specialty Clinic"))
                .andExpect(jsonPath("$.subCity").value("Bole"))
                .andExpect(jsonPath("$.licenseNumber").value("LIC-1"));
        mvc.perform(json(put("/api/v1/admin/facilities/" + id), renamed).with(PROVIDER))
                .andExpect(status().isForbidden());
    }

    @Test
    void aFacilityCanCarryItsMasterFacilityRegisterId() throws Exception {
        Map<String, Object> first = facility("Synthetic Clinic", "CLINIC", "Addis Ababa", null);
        first.put("registerId", "SYN-0001");
        String body = mvc.perform(json(post("/api/v1/admin/facilities"), first).with(ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.registerId").value("SYN-0001"))
                .andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(body).get("id").asText();

        // One facility per register ID, whatever the letter case; nothing but the ID's own characters.
        Map<String, Object> second = facility("Another Clinic", "CLINIC", "Adama", null);
        second.put("registerId", "syn-0001");
        mvc.perform(json(post("/api/v1/admin/facilities"), second).with(ADMIN)).andExpect(status().isConflict());
        second.put("registerId", "SYN 0002; drop");
        mvc.perform(json(post("/api/v1/admin/facilities"), second).with(ADMIN)).andExpect(status().isBadRequest());
        second.put("registerId", "SYN-0002");
        mvc.perform(json(post("/api/v1/admin/facilities"), second).with(ADMIN)).andExpect(status().isCreated());

        // Left out on update it stays; blank clears it.
        Map<String, Object> update = facility("Synthetic Clinic", "CLINIC", "Addis Ababa", null);
        mvc.perform(json(put("/api/v1/admin/facilities/" + id), update).with(ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.registerId").value("SYN-0001"));
        update.put("registerId", "SYN-0002");
        mvc.perform(json(put("/api/v1/admin/facilities/" + id), update).with(ADMIN)).andExpect(status().isConflict());
        update.put("registerId", "");
        mvc.perform(json(put("/api/v1/admin/facilities/" + id), update).with(ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.registerId").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void searchFindsActiveFacilitiesByNameTypeAndCity() throws Exception {
        create("Synthetic General Hospital", "HOSPITAL", "Addis Ababa", null);
        create("Synthetic Family Clinic", "CLINIC", "Addis Ababa", null);
        create("Synthetic Lake Clinic", "CLINIC", "Hawassa", null);
        String closed = create("Synthetic Closed Clinic", "CLINIC", "Addis Ababa", null);
        mvc.perform(post("/api/v1/admin/facilities/" + closed + "/suspend").with(ADMIN).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUSPENDED"));

        mvc.perform(get("/api/v1/facilities").param("type", "CLINIC").param("city", "addis ababa").with(PATIENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].name", contains("Synthetic Family Clinic")));
        mvc.perform(get("/api/v1/facilities").param("q", "clinic").with(PROVIDER))
                .andExpect(jsonPath("$.content[*].name", contains("Synthetic Family Clinic", "Synthetic Lake Clinic")));
        mvc.perform(get("/api/v1/facilities").param("q", "%").with(PATIENT))
                .andExpect(jsonPath("$.totalElements").value(0));

        mvc.perform(get("/api/v1/facilities/" + closed).with(PATIENT)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/facilities/" + closed).with(ADMIN)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/facilities").param("status", "SUSPENDED").with(ADMIN))
                .andExpect(jsonPath("$.content[*].name", contains("Synthetic Closed Clinic")));
        mvc.perform(get("/api/v1/admin/facilities").with(PROVIDER)).andExpect(status().isForbidden());
    }

    @Test
    void providersCanWorkAtSeveralFacilities() throws Exception {
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Synthetic");
        provider = providers.saveAndFlush(provider);
        String hospital = create("Synthetic General Hospital", "HOSPITAL", "Addis Ababa", null);
        String clinic = create("Synthetic Family Clinic", "CLINIC", "Addis Ababa", null);
        String link = "/api/v1/admin/facilities/" + hospital + "/providers/" + provider.getId();

        mvc.perform(put(link).with(PROVIDER).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(put(link).with(ADMIN).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(put(link).with(ADMIN).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(put("/api/v1/admin/facilities/" + clinic + "/providers/" + provider.getId())
                .with(ADMIN).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/facilities/" + hospital).with(PATIENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facility.name").value("Synthetic General Hospital"))
                .andExpect(jsonPath("$.providers[*].displayName", contains("Dr. Synthetic")));

        mvc.perform(delete(link).with(ADMIN).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/facilities/" + hospital).with(PATIENT))
                .andExpect(jsonPath("$.providers").isEmpty());
        mvc.perform(get("/api/v1/facilities/" + clinic).with(PATIENT))
                .andExpect(jsonPath("$.providers[*].displayName", contains("Dr. Synthetic")));

        mvc.perform(post("/api/v1/admin/facilities/" + hospital + "/suspend").with(ADMIN).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(put(link).with(ADMIN).with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/admin/facilities/" + clinic + "/providers/00000000-0000-0000-0000-000000000000")
                .with(ADMIN).with(csrf())).andExpect(status().isNotFound());
    }

    private String create(String name, String type, String city, String license) throws Exception {
        String body = mvc.perform(json(post("/api/v1/admin/facilities"), facility(name, type, city, license)).with(ADMIN))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("id").asText();
    }

    private static Map<String, Object> facility(String name, String type, String city, String license) {
        Map<String, Object> facility = new HashMap<>();
        facility.put("name", name);
        facility.put("type", type);
        facility.put("ownership", "PRIVATE");
        facility.put("region", city.equals("Addis Ababa") ? "Addis Ababa" : "Synthetic Region");
        facility.put("city", city);
        facility.put("phone", "+251 11 000 0000");
        facility.put("licenseNumber", license);
        return facility;
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
    }
}
