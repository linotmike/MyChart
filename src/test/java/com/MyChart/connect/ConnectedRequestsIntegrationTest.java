package com.MyChart.connect;

import com.MyChart.models.*;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.ProviderFacilityAffiliationRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:connected-requests-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ConnectedRequestsIntegrationTest {
    private static final String DOCTOR = "dr.meron@example.test", PATIENT = "patient.connected@example.test";
    private static final RequestPostProcessor ADMIN = user("admin@example.test").roles("PLATFORM_ADMIN");
    private static final RequestPostProcessor DOCTOR_USER = user(DOCTOR).roles("PROVIDER");
    private static final RequestPostProcessor PATIENT_USER = user(PATIENT).roles("PATIENT");

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private FacilityRepository facilities;
    @Autowired private ProviderFacilityAffiliationRepository affiliations;
    @Autowired private PasswordHasher hasher;
    @MockitoBean private JavaMailSender mail;

    private UUID hospital;
    private String key;
    private String patient;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"integration_imports", "integration_resource_versions", "patient_merges", "patient_identity_matches", "activation_codes", "facility_requests", "lab_result_components", "lab_results",
                "refill_requests", "medications", "conditions", "allergies", "appointments", "encounters", "patient_identifiers",
                "integration_clients", "patient_provider_grants", "access_events", "provider_facility_affiliations", "patients",
                "providers", "facilities", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        hospital = facilities.saveAndFlush(new Facility("Synthetic General Hospital", FacilityType.HOSPITAL,
                FacilityOwnership.PUBLIC, "Addis Ababa", "Addis Ababa")).getId();
        Provider doctor = new Provider();
        doctor.setDisplayName("Dr. Meron Synthetic");
        doctor.setAccount(accounts.saveAndFlush(new Account(DOCTOR, hasher.hash("synthetic password 1"), AccountRole.PROVIDER)));
        affiliations.saveAndFlush(new ProviderFacilityAffiliation(providers.saveAndFlush(doctor).getId(), hospital));
        key = connect(hospital);
        fhir(post("/fhir/r4"), key, """
                {"resourceType":"Bundle","type":"transaction","entry":[
                  {"resource":{"resourceType":"Patient","id":"2001","name":[{"family":"Haile","given":["Liya"]}],"birthDate":"1992-04-15"}},
                  {"resource":{"resourceType":"Practitioner","id":"dr-meron","name":[{"text":"Dr. Meron"}],"telecom":[{"system":"email","value":"dr.meron@example.test"}]}},
                  {"resource":{"resourceType":"MedicationRequest","id":"rx-9","status":"active","subject":{"reference":"Patient/2001"},
                    "medicationCodeableConcept":{"text":"Metformin"},"requester":{"reference":"Practitioner/dr-meron"},
                    "dosageInstruction":[{"text":"Twice daily with food"}],"dispenseRequest":{"numberOfRepeatsAllowed":3}}},
                  {"resource":{"resourceType":"Appointment","id":"apt-9","status":"booked","start":"2031-03-01T10:00:00+03:00",
                    "participant":[{"actor":{"reference":"Patient/2001"}},{"actor":{"reference":"Practitioner/dr-meron"}}]}}]}""")
                .andExpect(status().isOk());
        patient = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM patients", String.class);
    }

    @Test
    void refillsVisitsAndCancellationsGoToTheHospitalAndItsAnswersComeBack() throws Exception {
        link(patient, PATIENT);
        String base = "/api/v1/patients/" + patient;
        String medication = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM medications", String.class);
        String appointment = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM appointments", String.class);

        mvc.perform(post(base + "/medications/" + medication + "/refill-requests").with(PATIENT_USER).with(csrf()))
                .andExpect(status().is2xxSuccessful());
        // The hospital answers it, not the MyChart doctor: it is not in the In Basket and cannot be decided here.
        mvc.perform(get("/api/v1/inbox/refill-requests").with(DOCTOR_USER)).andExpect(jsonPath("$.length()").value(0));
        String refill = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM refill_requests", String.class);
        mvc.perform(put(base + "/refill-requests/" + refill + "/decision").with(DOCTOR_USER).with(csrf()).contentType("application/json")
                .content("{\"decision\":\"APPROVED\"}")).andExpect(status().isBadRequest());

        mvc.perform(get(base + "/connected-facilities").with(PATIENT_USER))
                .andExpect(jsonPath("$[0].name").value("Synthetic General Hospital"));
        send(post(base + "/facility-requests/appointment"), PATIENT_USER, Map.of("facilityId", hospital.toString(), "details", ""))
                .andExpect(status().isBadRequest());
        send(post(base + "/facility-requests/appointment"), PATIENT_USER,
                Map.of("facilityId", hospital.toString(), "details", "Follow-up for diabetes, mornings please")).andExpect(status().isCreated());
        mvc.perform(post(base + "/appointments/" + appointment + "/cancel").with(PATIENT_USER).with(csrf()))
                .andExpect(status().isBadRequest());
        send(post(base + "/appointments/" + appointment + "/cancellation-request"), PATIENT_USER, Map.of("details", "Travelling"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.appointmentId").value(appointment));
        send(post(base + "/appointments/" + appointment + "/cancellation-request"), PATIENT_USER, Map.of("details", "Again"))
                .andExpect(status().isConflict());

        // The EMR collects them as FHIR Tasks, oldest first.
        JsonNode tasks = json(fhir(get("/fhir/r4/Task"), key, null).andExpect(status().isOk()));
        assertEquals("searchset", tasks.get("type").asString());
        assertEquals(3, tasks.get("total").asInt());
        JsonNode refillTask = tasks.at("/entry/0/resource");
        assertEquals("refill", refillTask.at("/code/coding/0/code").asString());
        assertEquals("Patient/2001", refillTask.at("/for/reference").asString());
        assertEquals("MedicationRequest/rx-9", refillTask.at("/focus/reference").asString());
        assertEquals("appointment", tasks.at("/entry/1/resource/code/coding/0/code").asString());
        assertEquals("Follow-up for diabetes, mornings please", tasks.at("/entry/1/resource/description").asString());
        assertEquals("Appointment/apt-9", tasks.at("/entry/2/resource/focus/reference").asString());

        String refillTaskId = refillTask.get("id").asString();
        fhir(put("/fhir/r4/Task/" + refillTaskId), key, "{\"resourceType\":\"Task\",\"status\":\"requested\"}").andExpect(status().isBadRequest());
        fhir(put("/fhir/r4/Task/" + refillTaskId), key,
                "{\"resourceType\":\"Task\",\"status\":\"completed\",\"note\":[{\"text\":\"Ready at the hospital pharmacy\"}]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("completed"));
        fhir(put("/fhir/r4/Task/" + refillTaskId), key, "{\"resourceType\":\"Task\",\"status\":\"rejected\"}").andExpect(status().isConflict());
        assertEquals("APPROVED", jdbc.queryForObject("SELECT status FROM refill_requests", String.class));
        assertEquals(2, jdbc.queryForObject("SELECT refills_left FROM medications", Integer.class));
        assertEquals("Ready at the hospital pharmacy", jdbc.queryForObject("SELECT decision_note FROM refill_requests", String.class));

        String visitTaskId = tasks.at("/entry/1/resource/id").asString();
        fhir(put("/fhir/r4/Task/" + visitTaskId), key,
                "{\"resourceType\":\"Task\",\"status\":\"rejected\",\"statusReason\":{\"text\":\"Please call to book\"}}").andExpect(status().isOk());
        mvc.perform(get(base + "/facility-requests").with(PATIENT_USER)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[?(@.kind=='APPOINTMENT')].status").value("REJECTED"))
                .andExpect(jsonPath("$[?(@.kind=='APPOINTMENT')].responseNote").value("Please call to book"));
        assertEquals(1, json(fhir(get("/fhir/r4/Task"), key, null)).get("total").asInt());
        assertEquals(3, json(fhir(get("/fhir/r4/Task?status=requested,completed,rejected"), key, null)).get("total").asInt());

        // Another facility's key sees none of it.
        UUID clinic = facilities.saveAndFlush(new Facility("Other Clinic", FacilityType.CLINIC, FacilityOwnership.PRIVATE, "Addis Ababa", "Addis Ababa")).getId();
        String otherKey = connect(clinic);
        assertEquals(0, json(fhir(get("/fhir/r4/Task"), otherKey, null)).get("total").asInt());
        fhir(get("/fhir/r4/Task/" + visitTaskId), otherKey, null).andExpect(status().isNotFound());
        fhir(put("/fhir/r4/Task/" + visitTaskId), otherKey, "{\"resourceType\":\"Task\",\"status\":\"completed\"}").andExpect(status().isNotFound());
    }

    @Test
    void disabledWorkflowsKeepRecordsVisibleButRejectNewExternalRequests() throws Exception {
        link(patient, PATIENT);
        String base = "/api/v1/patients/" + patient;
        String medication = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM medications", String.class);
        String appointment = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM appointments", String.class);
        mvc.perform(put("/api/v1/admin/facilities/" + hospital + "/capabilities").with(ADMIN).with(csrf())
                .contentType("application/json").content("""
                        {"clinical":"EXTERNAL","scheduling":"DISABLED","refills":"DISABLED","billing":"NATIVE"}
                        """)).andExpect(status().isOk());
        mvc.perform(get(base + "/medications").with(PATIENT_USER)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].refillAllowed").value(false));
        mvc.perform(get(base + "/appointments").with(PATIENT_USER)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].cancellationAllowed").value(false));
        mvc.perform(get(base + "/connected-facilities").with(PATIENT_USER)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(base + "/medications/" + medication + "/refill-requests").with(PATIENT_USER).with(csrf()))
                .andExpect(status().isBadRequest());
        send(post(base + "/appointments/" + appointment + "/cancellation-request"), PATIENT_USER, Map.of("details", "Synthetic request"))
                .andExpect(status().isBadRequest());
        send(post(base + "/facility-requests/appointment"), PATIENT_USER, Map.of("facilityId", hospital.toString(), "details", "Synthetic visit"))
                .andExpect(status().isNotFound());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM refill_requests", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM facility_requests", Integer.class));
    }

    @Test
    void anActivationCodeFromTheChartOrTheEmrLetsThePatientJoinOnce() throws Exception {
        // The hospital's EMR asks for a code to print; a newer code from the chart replaces it.
        JsonNode fromEmr = json(fhir(post("/fhir/r4/Patient/2001/$activation-code"), key, null).andExpect(status().isOk()));
        assertEquals("Parameters", fromEmr.get("resourceType").asString());
        String emrCode = fromEmr.at("/parameter/0/valueString").asString();
        assertTrue(emrCode.matches("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}"), emrCode);
        fhir(post("/fhir/r4/Patient/unknown/$activation-code"), key, null).andExpect(status().isNotFound());

        String code = json(mvc.perform(post("/api/v1/patients/" + patient + "/activation-code").with(DOCTOR_USER).with(csrf()))
                .andExpect(status().isCreated())).get("code").asString();
        activate(emrCode, "1992-04-15", "liya@example.test").andExpect(status().isBadRequest());
        activate(code, "1992-04-16", "liya@example.test").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("don't match")));
        activate(code, "1992-04-15", DOCTOR).andExpect(status().isConflict());
        activate(code.toLowerCase().replace("-", " "), "1992-04-15", "Liya@Example.test").andExpect(status().isNoContent());
        assertEquals("liya@example.test", jdbc.queryForObject(
                "SELECT a.email FROM patients p JOIN accounts a ON a.id = p.account_id", String.class));
        activate(code, "1992-04-15", "someone.else@example.test").andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/patients/" + patient + "/activation-code").with(DOCTOR_USER).with(csrf())).andExpect(status().isConflict());
        fhir(post("/fhir/r4/Patient/2001/$activation-code"), key, null).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/auth/login").param("email", "liya@example.test").param("password", "a synthetic sign-up password").with(csrf()))
                .andExpect(status().isNoContent());
    }

    private ResultActions activate(String code, String dob, String email) throws Exception {
        return mvc.perform(post("/api/v1/activation").with(csrf()).contentType("application/json").content(mapper.writeValueAsString(
                Map.of("code", code, "dateOfBirth", dob, "email", email, "password", "a synthetic sign-up password"))));
    }

    private void link(String patientId, String email) {
        Account account = accounts.saveAndFlush(new Account(email, hasher.hash("synthetic password 2"), AccountRole.PATIENT));
        jdbc.update("UPDATE patients SET account_id = ? WHERE id = CAST(? AS UUID)", account.getId(), patientId);
    }

    private String connect(UUID facility) throws Exception {
        mvc.perform(put("/api/v1/admin/facilities/" + facility + "/connection").with(ADMIN).with(csrf()).contentType("application/json")
                .content("{\"recordSystem\":\"EXTERNAL\",\"externalSystemName\":\"Synthetic EMR\"}")).andExpect(status().isOk());
        return json(mvc.perform(post("/api/v1/admin/facilities/" + facility + "/integration-keys").with(ADMIN).with(csrf())
                .contentType("application/json").content("{\"name\":\"EMR\"}")).andExpect(status().isCreated())).get("key").asString();
    }

    private ResultActions fhir(MockHttpServletRequestBuilder request, String key, String body) throws Exception {
        request.header("Authorization", "Bearer " + key);
        if (body != null) request.contentType("application/fhir+json").content(body);
        return mvc.perform(request);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, RequestPostProcessor who, Map<String, String> body) throws Exception {
        return mvc.perform(request.with(who).with(csrf()).contentType("application/json").content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
