package com.MyChart;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.PasswordHasher;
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
import org.springframework.test.web.servlet.ResultActions;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:patient-identity-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PatientIdentityIntegrationTest {
    private static final String FAYDA = "123456789012";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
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
        provider("owner@example.test");
        provider("other@example.test");
    }

    @Test
    void identifiersAreNormalizedAndANationalIdBelongsToOnePatient() throws Exception {
        create("owner@example.test", patient("Abebe", "1990-01-01", "1234 5678 9012", "0911 23 45 67", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.nationalId").value(FAYDA))
                .andExpect(jsonPath("$.phoneNumber").value("+251911234567"));

        // Another provider at another clinic registers the same person: refused, without revealing the record.
        create("other@example.test", patient("Abebe", "1990-01-01", FAYDA, null, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("patient-exists"))
                .andExpect(jsonPath("$.id").doesNotExist());
        create("owner@example.test", patient("Abebe", "1990-01-01", "12345", null, null))
                .andExpect(status().isBadRequest());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM patients", Integer.class));
    }

    @Test
    void samePhoneAndBirthDateNeedsConfirmationButASharedFamilyPhoneIsFine() throws Exception {
        create("owner@example.test", patient("Abebe", "1990-01-01", null, "0911234567", null))
                .andExpect(status().isCreated());
        // A family member with the same phone but a different birth date is not flagged.
        create("owner@example.test", patient("Almaz", "2015-06-01", null, "+251911234567", null))
                .andExpect(status().isCreated());

        create("other@example.test", patient("Abebe", "1990-01-01", null, "911234567", null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("possible-duplicate"));
        create("other@example.test", patient("Abebe", "1990-01-01", null, "911234567", true))
                .andExpect(status().isCreated());
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM patients", Integer.class));
    }

    @Test
    void onlyTheOwnerOrThePatientCanChangeIdentifiers() throws Exception {
        String first = id(create("owner@example.test", patient("Abebe", "1990-01-01", null, null, null)));
        String second = id(create("owner@example.test", patient("Almaz", "1992-02-02", FAYDA, null, null)));
        String path = "/api/v1/patients/" + first + "/identifiers";

        update(path, "owner@example.test", "PROVIDER", Map.of("nationalId", "999999999999", "phoneNumber", "0712345678"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nationalId").value("999999999999"))
                .andExpect(jsonPath("$.phoneNumber").value("+251712345678"));
        update(path, "owner@example.test", "PROVIDER", Map.of("nationalId", FAYDA))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("patient-exists"));
        update(path, "other@example.test", "PROVIDER", Map.of("nationalId", "888888888888"))
                .andExpect(status().isForbidden());

        Account patientAccount = accounts.saveAndFlush(
                new Account("abebe@example.test", hasher.hash("synthetic identity password"), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = CAST(? AS UUID)", patientAccount.getId(), first);
        update(path, "abebe@example.test", "PATIENT", Map.of("phoneNumber", "0911000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phoneNumber").value("+251911000000"))
                .andExpect(jsonPath("$.nationalId").doesNotExist());
        update("/api/v1/patients/" + second + "/identifiers", "abebe@example.test", "PATIENT", Map.of())
                .andExpect(status().isForbidden());
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM access_events WHERE action = 'PATIENT_IDENTIFIERS_UPDATE' AND outcome = 'DENIED'",
                Integer.class));
    }

    private static Map<String, Object> patient(String givenName, String dateOfBirth, String nationalId,
                                               String phoneNumber, Boolean acknowledge) {
        Map<String, Object> body = new HashMap<>();
        body.put("givenName", givenName);
        body.put("familyName", "Synthetic");
        body.put("dateOfBirth", dateOfBirth);
        body.put("nationalId", nationalId);
        body.put("phoneNumber", phoneNumber);
        body.put("acknowledgePossibleDuplicate", acknowledge);
        return body;
    }

    private ResultActions create(String provider, Map<String, Object> body) throws Exception {
        return mvc.perform(post("/api/v1/patients").with(user(provider).roles("PROVIDER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private ResultActions update(String path, String email, String role, Map<String, ?> body) throws Exception {
        return mvc.perform(put(path).with(user(email).roles(role)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private String id(ResultActions result) throws Exception {
        return mapper.readTree(result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .get("id").asText();
    }

    private void provider(String email) {
        Account account = accounts.saveAndFlush(
                new Account(email, hasher.hash("synthetic identity password"), AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setDisplayName(email);
        provider.setAccount(account);
        providers.saveAndFlush(provider);
    }
}
