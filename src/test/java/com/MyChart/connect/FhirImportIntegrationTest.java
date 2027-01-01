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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:fhir-import-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class FhirImportIntegrationTest {
    private static final String DOCTOR = "dr.alem@example.test";
    private static final RequestPostProcessor ADMIN = user("admin@example.test").roles("PLATFORM_ADMIN");
    private static final RequestPostProcessor DOCTOR_USER = user(DOCTOR).roles("PROVIDER");

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private FacilityRepository facilities;
    @Autowired private ProviderFacilityAffiliationRepository affiliations;
    @Autowired private PasswordHasher hasher;
    @MockitoBean private JavaMailSender mail;
    @MockitoSpyBean private SynchronizationService synchronization;
    @Autowired private FhirImportService imports;

    private UUID hospital;
    private String key;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : new String[] {"integration_imports", "integration_resource_versions", "doctor_review_items", "patient_merges", "patient_identity_matches", "lab_result_components", "lab_results", "refill_requests", "medications",
                "conditions", "allergies", "appointments", "encounters", "patient_identifiers", "integration_clients",
                "patient_provider_grants", "access_events", "provider_facility_affiliations", "patients", "providers",
                "facilities", "accounts"}) {
            jdbc.update("DELETE FROM " + table);
        }
        // Decisions are recorded against a real administrator account.
        accounts.saveAndFlush(new Account("admin@example.test", hasher.hash("synthetic admin password"), AccountRole.PLATFORM_ADMIN));
        hospital = facility("St. Synthetic Hospital");
        Provider doctor = new Provider();
        doctor.setDisplayName("Dr. Alem Synthetic");
        doctor.setAccount(accounts.saveAndFlush(new Account(DOCTOR, hasher.hash("synthetic password 1"), AccountRole.PROVIDER)));
        doctor = providers.saveAndFlush(doctor);
        affiliations.saveAndFlush(new ProviderFacilityAffiliation(doctor.getId(), hospital));
        key = connect(hospital);
    }

    @Test
    void sourceVersionsRejectStaleAndAmbiguousUpdatesAndRecordFailedAttempts() throws Exception {
        String initial = versionedBundle("active", "v2", "2026-12-22T08:00:00Z");
        fhir(key, initial.replace("\"resourceType\":\"Condition\",\"id\":\"cond-1\"",
                "\"id\":\"cond-1\",\"resourceType\":\"Condition\"")).andExpect(status().isOk());
        fhir(key, initial).andExpect(status().isOk());
        assertEquals(1, count("conditions"));
        fhir(key, versionedBundle("resolved", "v1", "2026-12-21T08:00:00Z"))
                .andExpect(status().isConflict());
        fhir(key, versionedBundle("resolved", "v2", "2026-12-23T08:00:00Z"))
                .andExpect(status().isConflict());
        fhir(key, versionedBundle("resolved", "v3", "2026-12-22T08:00:00Z"))
                .andExpect(status().isConflict());
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM conditions", String.class));
        fhir(key, versionedBundle("resolved", "v3", "2026-12-23T08:00:00Z"))
                .andExpect(status().isOk());
        assertEquals("RESOLVED", jdbc.queryForObject("SELECT status FROM conditions", String.class));
        fhir(key, bundle("transaction", "active")).andExpect(status().isConflict());
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM integration_imports WHERE status = 'FAILED'", Integer.class));
        mvc.perform(get("/api/v1/admin/facilities/" + hospital + "/synchronization").with(ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.attempts.length()").value(7));
        mvc.perform(get("/api/v1/admin/facilities/" + hospital + "/synchronization").with(DOCTOR_USER))
                .andExpect(status().isForbidden());
    }

    @Test
    void batchProgressRemainsAccurateIfFinalizationFailsAfterEntriesCommit() throws Exception {
        JsonNode payload = mapper.readTree(bundle("batch", "active"));
        doThrow(new IllegalStateException("Synthetic completion failure")).when(synchronization)
                .finish(any(UUID.class), anyInt(), anyInt());
        assertThrows(IllegalStateException.class, () -> imports.importBundle(hospital, payload));
        assertEquals(1, count("patients"));
        assertEquals(payload.path("entry").size(), jdbc.queryForObject(
                "SELECT accepted_count FROM integration_imports WHERE status = 'FAILED'", Integer.class));
    }

    @Test
    void opaqueVersionWithoutATimestampRequiresAnExplicitConflictResolution() throws Exception {
        String initial = versionedBundle("active", "opaque-first", null);
        fhir(key, initial).andExpect(status().isOk());
        fhir(key, initial).andExpect(status().isOk());
        fhir(key, versionedBundle("resolved", "opaque-next", "2026-12-23T08:00:00Z"))
                .andExpect(status().isConflict());
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM conditions", String.class));
    }

    @Test
    void aBatchCannotApplyAReportUsingAnOlderObservation() throws Exception {
        String initial = bundle("transaction", "active").replace("\"id\":\"obs-1\",\"status\"",
                "\"id\":\"obs-1\",\"meta\":{\"versionId\":\"v2\",\"lastUpdated\":\"2026-12-22T08:00:00Z\"},\"status\"");
        fhir(key, initial).andExpect(status().isOk());
        String stale = initial.replace("\"type\":\"transaction\"", "\"type\":\"batch\"")
                .replace("\"v2\"", "\"v1\"").replace("2026-12-22T08:00:00Z", "2026-12-21T08:00:00Z")
                .replace("\"value\":212", "\"value\":77");
        JsonNode response = json(fhir(key, stale).andExpect(status().isOk()));
        assertEquals("409 Conflict", response.at("/entry/0/response/status").asString());
        assertEquals("409 Conflict", response.at("/entry/1/response/status").asString());
        assertEquals("212", jdbc.queryForObject("SELECT result_value FROM lab_result_components WHERE name = 'Total cholesterol'", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM integration_imports WHERE status = 'PARTIAL' AND rejected_count = 2", Integer.class));
        String invalidDependency = initial.replace("\"type\":\"transaction\"", "\"type\":\"batch\"")
                .replace("\"id\":\"obs-1\"", "\"id\":\"\"").replace("\"value\":212", "\"value\":77");
        JsonNode invalidResponse = json(fhir(key, invalidDependency).andExpect(status().isOk()));
        assertEquals("400 Bad Request", invalidResponse.at("/entry/0/response/status").asString());
        assertEquals("400 Bad Request", invalidResponse.at("/entry/1/response/status").asString());
        assertEquals("212", jdbc.queryForObject("SELECT result_value FROM lab_result_components WHERE name = 'Total cholesterol'", String.class));
    }

    @Test
    void concurrentIdenticalImportsDoNotDuplicateClinicalRows() throws Exception {
        String payload = versionedBundle("active", "v1", "2026-12-22T08:00:00Z");
        try (var workers = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            var first = workers.submit(() -> {
                start.await();
                return fhir(key, payload).andReturn().getResponse().getStatus();
            });
            var second = workers.submit(() -> {
                start.await();
                return fhir(key, payload).andReturn().getResponse().getStatus();
            });
            start.countDown();
            assertEquals(200, first.get(20, TimeUnit.SECONDS));
            assertEquals(200, second.get(20, TimeUnit.SECONDS));
        }
        assertEquals(1, count("patients"));
        assertEquals(1, count("conditions"));
        assertEquals(3, count("lab_result_components"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM integration_imports WHERE status = 'SUCCEEDED'", Integer.class));
    }

    @Test
    void workflowOverridesRejectOnlyTheDisabledExternalDomain() throws Exception {
        mvc.perform(put("/api/v1/admin/facilities/" + hospital + "/capabilities").with(DOCTOR_USER).with(csrf())
                        .contentType("application/json").content("""
                                {"clinical":"DISABLED","scheduling":"EXTERNAL","refills":"DISABLED","billing":"NATIVE"}
                                """)).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/admin/facilities/" + hospital + "/capabilities").with(ADMIN).with(csrf())
                        .contentType("application/json").content("""
                                {"clinical":"DISABLED","scheduling":"EXTERNAL","refills":"DISABLED","billing":"NATIVE"}
                                """)).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = 'FACILITY_CAPABILITY_UPDATE' AND outcome = 'ALLOWED'", Integer.class));
        fhir(key, bundle("transaction", "active")).andExpect(status().isBadRequest());
        assertEquals(0, count("patients"), "A failed transaction must roll back identity and clinical rows");
        assertEquals(0, count("integration_resource_versions"));
        fhir(key, """
                {"resourceType":"Bundle","type":"transaction","entry":[
                  {"resource":{"resourceType":"Patient","id":"p-scheduling","name":[{"given":["Synthetic"],"family":"Patient"}],"birthDate":"1990-01-01"}}]}
                """).andExpect(status().isOk());
        mvc.perform(put("/api/v1/admin/facilities/" + hospital + "/capabilities").with(ADMIN).with(csrf())
                        .contentType("application/json").content("""
                                {"clinical":"EXTERNAL","scheduling":"NATIVE","refills":"EXTERNAL","billing":"EXTERNAL"}
                                """)).andExpect(status().isBadRequest());
    }

    @Test
    void aLaboratorySystemCanSendResultsWhileEverythingElseIsChartedInMyChart() throws Exception {
        mvc.perform(put("/api/v1/admin/facilities/" + hospital + "/capabilities").with(ADMIN).with(csrf())
                        .contentType("application/json").content("""
                                {"clinical":"NATIVE","scheduling":"NATIVE","refills":"NATIVE","billing":"NATIVE","results":"EXTERNAL"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capabilities.clinical").value("NATIVE"))
                .andExpect(jsonPath("$.capabilities.results").value("EXTERNAL"));

        // A transaction with other clinical records is refused whole.
        fhir(key, bundle("transaction", "active")).andExpect(status().isBadRequest());
        assertEquals(0, count("patients"));

        // A batch keeps the patient and the result; the rest is refused.
        fhir(key, bundle("batch", "active")).andExpect(status().isOk());
        assertEquals(1, count("patients"));
        assertEquals(1, count("lab_results"));
        assertEquals(0, count("conditions"));
        assertEquals(0, count("allergies"));
        assertEquals(0, count("medications"));
        assertEquals(0, count("encounters"));
        assertEquals(0, count("appointments"));

        // Doctors chart here in MyChart, but don't type in results this facility's system sends.
        UUID patient = jdbc.queryForObject("SELECT id FROM patients", UUID.class);
        jdbc.update("UPDATE patients SET owner_provider_id = (SELECT id FROM providers WHERE account_id IS NOT NULL)");
        String result = """
                {"name":"Synthetic panel","collectedAt":"2026-12-01T08:00:00Z","status":"FINAL","performingFacilityId":"%s",
                 "components":[{"name":"Hemoglobin","value":"13.1","unit":"g/dL","abnormal":false}],"release":false}
                """;
        mvc.perform(post("/api/v1/patients/" + patient + "/results").with(DOCTOR_USER).with(csrf())
                        .contentType("application/json").content(result.formatted(hospital)))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/patients/" + patient + "/results").with(DOCTOR_USER).with(csrf())
                        .contentType("application/json").content(result.replace("\"performingFacilityId\":\"%s\",", "")))
                .andExpect(status().isCreated());
    }

    @Test
    void resultsFollowClinicalRecordsUnlessSetSeparately() throws Exception {
        mvc.perform(put("/api/v1/admin/facilities/" + hospital + "/capabilities").with(ADMIN).with(csrf())
                        .contentType("application/json").content("""
                                {"clinical":"DISABLED","scheduling":"EXTERNAL","refills":"DISABLED","billing":"NATIVE"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capabilities.results").value("DISABLED"));
        mvc.perform(put("/api/v1/admin/facilities/" + hospital + "/capabilities").with(ADMIN).with(csrf())
                        .contentType("application/json").content("""
                                {"clinical":"EXTERNAL","scheduling":"EXTERNAL","refills":"EXTERNAL","billing":"NATIVE","results":"NATIVE"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capabilities.results").value("NATIVE"));
        fhir(key, bundle("batch", "active")).andExpect(status().isOk());
        assertEquals(1, count("conditions"));
        assertEquals(0, count("lab_results"));
    }

    @Test
    void theTimelineShowsEveryEntryWithItsSourceAndWhenTheFacilityLastSent() throws Exception {
        fhir(key, bundle("transaction", "active")).andExpect(status().isOk());
        UUID patient = jdbc.queryForObject("SELECT id FROM patients", UUID.class);
        // A MyChart doctor also records a health issue directly.
        mvc.perform(post("/api/v1/patients/" + patient + "/conditions").with(DOCTOR_USER).with(csrf())
                        .contentType("application/json")
                        .content("{\"name\":\"Synthetic native issue\",\"icd10Code\":\"\",\"onsetDate\":null}"))
                .andExpect(status().isCreated());

        JsonNode timeline = mapper.readTree(mvc.perform(get("/api/v1/patients/" + patient + "/timeline").with(DOCTOR_USER))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        java.util.Set<String> kinds = new java.util.HashSet<>();
        timeline.path("entries").forEach(e -> kinds.add(e.path("kind").asString()));
        timeline.path("upcoming").forEach(e -> kinds.add(e.path("kind").asString()));
        assertEquals(java.util.Set.of("HEALTH_ISSUE", "ALLERGY", "MEDICATION", "RESULT", "VISIT", "APPOINTMENT"), kinds);

        // Imported entries name the facility; the native one has no source.
        long imported = 0, native_ = 0;
        for (JsonNode e : timeline.path("entries")) {
            if (e.path("source").isNull()) native_++;
            else { assertEquals("St. Synthetic Hospital", e.path("source").asString()); imported++; }
        }
        assertEquals(1, native_);
        assertTrue(imported >= 4);

        // Newest first.
        java.time.Instant previous = java.time.Instant.MAX;
        for (JsonNode e : timeline.path("entries")) {
            if (e.path("at").isNull()) { previous = java.time.Instant.MIN; continue; }
            java.time.Instant at = java.time.Instant.parse(e.path("at").asString());
            assertTrue(!at.isAfter(previous), "entries must be newest first");
            previous = at;
        }

        // The facility is listed with when it last sent records.
        assertEquals(1, timeline.path("sources").size());
        assertEquals("St. Synthetic Hospital", timeline.path("sources").get(0).path("name").asString());
        assertTrue(timeline.path("sources").get(0).path("connected").asBoolean());
        assertTrue(timeline.path("sources").get(0).hasNonNull("lastReceivedAt"));

        mvc.perform(get("/api/v1/patients/" + patient + "/timeline").with(ADMIN)).andExpect(status().isForbidden());

        // Every kind of record read for the timeline is in the access log, as on its own page.
        for (String action : new String[] {"CONDITION_LIST", "ALLERGY_LIST", "MEDICATION_LIST", "RESULT_LIST",
                "ENCOUNTER_LIST", "APPOINTMENT_LIST"}) {
            assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM access_events WHERE action = ? AND outcome = 'ALLOWED' AND patient_id = ?",
                    Integer.class, action, patient) >= 1, action + " should be logged");
        }
        // The synchronization history itself stays for administrators only.
        mvc.perform(get("/api/v1/admin/facilities/" + hospital + "/synchronization").with(DOCTOR_USER))
                .andExpect(status().isForbidden());
    }

    private String versionedBundle(String status, String version, String updated) throws Exception {
        var json = mapper.readTree(bundle("transaction", status));
        for (JsonNode entry : json.path("entry")) {
            if ("Condition".equals(entry.path("resource").path("resourceType").asString())) {
                ((tools.jackson.databind.node.ObjectNode) entry.get("resource")).putObject("meta")
                        .put("versionId", version).put("lastUpdated", updated);
            }
        }
        return mapper.writeValueAsString(json);
    }

    @Test
    void aTransactionBundleBuildsTheChartAndResendingUpdatesItInPlace() throws Exception {
        JsonNode response = json(fhir(key, bundle("transaction", "active")).andExpect(status().isOk()));
        assertEquals("transaction-response", response.get("type").asString());
        for (JsonNode entry : response.get("entry")) {
            assertTrue(entry.at("/response/status").asString().matches("20[01] .*"), entry.toString());
        }
        UUID patient = jdbc.queryForObject("SELECT id FROM patients", UUID.class);
        assertEquals(1, count("patients"));
        assertEquals("123456789012", jdbc.queryForObject("SELECT national_id FROM patients", String.class));
        assertEquals("+251911223344", jdbc.queryForObject("SELECT phone_number FROM patients", String.class));
        // The EMR named a MyChart doctor at this hospital by email, so they became the patient's primary doctor.
        assertEquals(DOCTOR, jdbc.queryForObject(
                "SELECT a.email FROM patients p JOIN providers r ON r.id = p.owner_provider_id JOIN accounts a ON a.id = r.account_id", String.class));
        assertEquals(1, count("conditions"));
        assertEquals(1, count("allergies"));
        assertEquals(1, count("medications"));
        assertEquals(1, count("encounters"));
        assertEquals(1, count("appointments"));
        assertEquals(1, count("lab_results"));
        assertEquals(3, count("lab_result_components"));
        assertEquals(2, count("patient_identifiers"));

        String base = "/api/v1/patients/" + patient;
        mvc.perform(get(base + "/conditions").with(DOCTOR_USER)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Essential hypertension"))
                .andExpect(jsonPath("$[0].icd10Code").value("I10"))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].source").value("St. Synthetic Hospital"));
        mvc.perform(get(base + "/medications").with(DOCTOR_USER))
                .andExpect(jsonPath("$[0].dose").value("5 mg")).andExpect(jsonPath("$[0].refillsLeft").value(2))
                .andExpect(jsonPath("$[0].prescribedBy").value("Dr. Alem Synthetic"));
        mvc.perform(get(base + "/results").with(DOCTOR_USER))
                .andExpect(jsonPath("$[0].released").value(false))
                .andExpect(jsonPath("$[0].components[0].flag").value("H"))
                .andExpect(jsonPath("$[0].source").value("St. Synthetic Hospital"));
        mvc.perform(get(base + "/appointments").with(DOCTOR_USER))
                .andExpect(jsonPath("$[0].providerName").value("Dr. Alem Synthetic"));

        // Imported entries are read-only in MyChart.
        String conditionId = jdbc.queryForObject("SELECT id FROM conditions", String.class);
        mvc.perform(put(base + "/conditions/" + conditionId + "/status").with(DOCTOR_USER).with(csrf())
                        .contentType("application/json").content("{\"status\":\"RESOLVED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("St. Synthetic Hospital")));

        // The EMR sends the same resources again with the condition resolved: updated, nothing duplicated.
        json(fhir(key, bundle("transaction", "resolved")).andExpect(status().isOk()));
        assertEquals(1, count("patients"));
        assertEquals(1, count("conditions"));
        assertEquals(3, count("lab_result_components"));
        assertEquals("RESOLVED", jdbc.queryForObject("SELECT status FROM conditions", String.class));
    }

    @Test
    void aBadTransactionSavesNothingAndABatchSavesWhatItCan() throws Exception {
        String orphan = """
                {"resourceType":"Bundle","type":"%s","entry":[
                  {"resource":{"resourceType":"Patient","id":"p1","name":[{"family":"Bekele","given":["Sara"]}],"birthDate":"1990-05-01"}},
                  {"resource":{"resourceType":"Condition","id":"c1","subject":{"reference":"Patient/unknown"},"code":{"text":"Asthma"}}}
                ]}""";
        fhir(key, orphan.formatted("transaction")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.resourceType").value("OperationOutcome"))
                .andExpect(jsonPath("$.issue[0].diagnostics").value(org.hamcrest.Matchers.containsString("Patient/unknown")));
        assertEquals(0, count("patients"));

        JsonNode batch = json(fhir(key, orphan.formatted("batch")).andExpect(status().isOk()));
        assertEquals("201 Created", batch.at("/entry/0/response/status").asString());
        assertEquals("400 Bad Request", batch.at("/entry/1/response/status").asString());
        assertEquals(1, count("patients"));
        assertEquals(0, count("conditions"));
    }

    @Test
    void onlyAValidKeyForAConnectedFacilityGetsIn() throws Exception {
        mvc.perform(get("/fhir/r4/metadata")).andExpect(status().isOk())
                .andExpect(jsonPath("$.resourceType").value("CapabilityStatement"));
        String minimal = """
                {"resourceType":"Bundle","type":"batch","entry":[
                  {"resource":{"resourceType":"Patient","id":"p9","name":[{"family":"Tadesse","given":["Kidus"]}],"birthDate":"2001-01-01"}}]}""";
        mvc.perform(post("/fhir/r4").contentType("application/fhir+json").content(minimal))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.resourceType").value("OperationOutcome"));
        fhir("mcfk_not-a-real-key", minimal).andExpect(status().isUnauthorized());
        fhir(key, minimal).andExpect(status().isOk());
        // A browser session cannot reach it, and the web API does not accept keys.
        mvc.perform(get("/api/v1/patients").header("Authorization", "Bearer " + key)).andExpect(status().isUnauthorized());

        UUID keyId = UUID.fromString(jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM integration_clients", String.class));
        mvc.perform(delete("/api/v1/admin/facilities/" + hospital + "/integration-keys/" + keyId).with(ADMIN).with(csrf()))
                .andExpect(status().isNoContent());
        fhir(key, minimal).andExpect(status().isUnauthorized());

        String second = connect(hospital);
        mvc.perform(put("/api/v1/admin/facilities/" + hospital + "/connection").with(ADMIN).with(csrf())
                .contentType("application/json").content("{\"recordSystem\":\"MYCHART\"}")).andExpect(status().isOk());
        fhir(second, minimal).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/facilities/" + hospital + "/integration-keys").with(ADMIN))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].keyPrefix").value(second.substring(0, 12)));
    }

    @Test
    void aMatchingFaydaNumberIsOfferedForReviewNeverLinkedAutomatically() throws Exception {
        UUID clinic = facility("Synthetic Family Clinic");
        String clinicKey = connect(clinic);
        fhir(key, bundle("transaction", "active")).andExpect(status().isOk());
        String atClinic = """
                {"resourceType":"Bundle","type":"transaction","entry":[
                  {"resource":{"resourceType":"Patient","id":"9001",
                    "identifier":[{"system":"urn:et:fayda","value":"1234 5678 9012"},{"system":"https://clinic.example/mrn","value":"C-77"}],
                    "name":[{"family":"Bekele","given":["Abebe"]}],"birthDate":"1984-03-12"}},
                  {"resource":{"resourceType":"AllergyIntolerance","id":"a-1","patient":{"reference":"Patient/9001"},
                    "code":{"text":"Sulfa drugs"},"reaction":[{"severity":"severe","manifestation":[{"text":"Rash"}]}]}}]}""";
        fhir(clinicKey, atClinic).andExpect(status().isOk());
        // Two records, kept apart until a person decides.
        assertEquals(2, count("patients"));
        assertEquals(1, count("patient_identity_matches"));
        mvc.perform(get("/api/v1/admin/identity-matches").with(DOCTOR_USER)).andExpect(status().isForbidden());
        JsonNode match = json(mvc.perform(get("/api/v1/admin/identity-matches").with(ADMIN)).andExpect(status().isOk())).get(0);
        assertTrue(match.get("reason").asString().contains("Fayda"));
        assertTrue(match.get("faydaMatches").asBoolean());
        assertEquals("Synthetic Family Clinic", match.at("/newer/registeredAt/0").asString());
        assertEquals("St. Synthetic Hospital", match.at("/existing/registeredAt/0").asString());
        assertEquals(1, match.at("/newer/entries/allergies").asInt());
        String id = match.get("id").asString();
        UUID hospitalPatient = UUID.fromString(match.at("/existing/id").asString());
        UUID clinicPatient = UUID.fromString(match.at("/newer/id").asString());
        UUID reviewItem = UUID.randomUUID();
        UUID provider = jdbc.queryForObject("SELECT id FROM providers", UUID.class);
        UUID creator = accounts.findByEmail(DOCTOR).orElseThrow().getId();
        jdbc.update("""
                INSERT INTO doctor_review_items (id, provider_id, patient_id, created_by, priority, summary, created_at)
                VALUES (?, ?, ?, ?, 'HIGH', 'Synthetic follow-up', CURRENT_TIMESTAMP)
                """, reviewItem, provider, clinicPatient, creator);

        mvc.perform(post("/api/v1/admin/identity-matches/" + id + "/link").with(ADMIN).with(csrf())
                .contentType("application/json").content("{\"note\":\"Same person, checked the Fayda card\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LINKED"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM allergies WHERE patient_id = ?", Integer.class, hospitalPatient));
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM patient_identifiers WHERE patient_id = ?", Integer.class, hospitalPatient));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM patients WHERE merged_into_id IS NULL", Integer.class));
        assertEquals(hospitalPatient, jdbc.queryForObject(
                "SELECT patient_id FROM doctor_review_items WHERE id = ?", UUID.class, reviewItem));
        mvc.perform(get("/api/v1/dashboard/providers/" + provider + "/review-items").with(DOCTOR_USER))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].patientId").value(hospitalPatient.toString()));
        // Later updates from the clinic now land on the one record.
        fhir(clinicKey, atClinic).andExpect(status().isOk())
                .andExpect(jsonPath("$.entry[0].response.location").value("Patient/" + hospitalPatient));
        assertEquals(2, count("patients"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM allergies WHERE patient_id = ?", Integer.class, hospitalPatient));

        mvc.perform(post("/api/v1/admin/identity-matches/" + id + "/link").with(ADMIN).with(csrf())).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/admin/identity-matches/" + id + "/unlink").with(ADMIN).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNLINKED"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM allergies WHERE patient_id = ?", Integer.class, hospitalPatient));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM patient_identifiers WHERE patient_id = ?", Integer.class, hospitalPatient));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM patients WHERE merged_into_id IS NULL", Integer.class));
        assertEquals(clinicPatient, jdbc.queryForObject(
                "SELECT patient_id FROM doctor_review_items WHERE id = ?", UUID.class, reviewItem));
        fhir(clinicKey, atClinic).andExpect(status().isOk())
                .andExpect(jsonPath("$.entry[0].response.location").value("Patient/" + clinicPatient));
    }

    private UUID facility(String name) {
        return facilities.saveAndFlush(new Facility(name, FacilityType.HOSPITAL, FacilityOwnership.PUBLIC, "Addis Ababa", "Addis Ababa")).getId();
    }

    private String connect(UUID facility) throws Exception {
        mvc.perform(put("/api/v1/admin/facilities/" + facility + "/connection").with(ADMIN).with(csrf())
                        .contentType("application/json")
                        .content("{\"recordSystem\":\"EXTERNAL\",\"externalSystemName\":\"Synthetic EMR\",\"autoReleaseResults\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recordSystem").value("EXTERNAL"));
        String issued = json(mvc.perform(post("/api/v1/admin/facilities/" + facility + "/integration-keys").with(ADMIN).with(csrf())
                .contentType("application/json").content("{\"name\":\"Synthetic EMR\"}")).andExpect(status().isCreated()))
                .get("key").asString();
        assertTrue(issued.startsWith("mcfk_"));
        return issued;
    }

    private ResultActions fhir(String key, String body) throws Exception {
        return mvc.perform(post("/fhir/r4").header("Authorization", "Bearer " + key)
                .contentType("application/fhir+json").content(body));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    /** A synthetic visit as a hospital EMR would send it: patient, doctor, problem, allergy, prescription, visit, booking and lab report. */
    private static String bundle(String type, String conditionStatus) {
        return """
                {"resourceType":"Bundle","type":"%s","entry":[
                  {"fullUrl":"urn:uuid:obs-1","resource":{"resourceType":"Observation","id":"obs-1","status":"final",
                    "code":{"text":"Total cholesterol"},"valueQuantity":{"value":212,"unit":"mg/dL"},
                    "referenceRange":[{"high":{"value":200}}]}},
                  {"resource":{"resourceType":"DiagnosticReport","id":"rep-1","status":"final",
                    "subject":{"reference":"Patient/1001"},"code":{"text":"Lipid panel"},"effectiveDateTime":"2026-01-10T09:00:00+03:00",
                    "resultsInterpreter":[{"reference":"Practitioner/dr-alem"}],"conclusion":"Slightly high.",
                    "contained":[{"resourceType":"Observation","id":"hdl","code":{"text":"HDL"},"valueQuantity":{"value":38,"unit":"mg/dL"},"referenceRange":[{"low":{"value":40}}]},
                                 {"resourceType":"Observation","id":"note","code":{"text":"Sample"},"valueString":"Fasting"}],
                    "result":[{"reference":"urn:uuid:obs-1"},{"reference":"#hdl"},{"reference":"#note"}]}},
                  {"resource":{"resourceType":"Condition","id":"cond-1","subject":{"reference":"Patient/1001"},
                    "code":{"text":"Essential hypertension","coding":[{"system":"http://hl7.org/fhir/sid/icd-10","code":"I10"}]},
                    "clinicalStatus":{"coding":[{"code":"%s"}]},"onsetDateTime":"2023-02-01","recorder":{"reference":"Practitioner/dr-alem"}}},
                  {"resource":{"resourceType":"AllergyIntolerance","id":"alg-1","patient":{"reference":"Patient/1001"},
                    "code":{"text":"Penicillin"},"criticality":"high","reaction":[{"manifestation":[{"text":"Hives"}]}]}},
                  {"resource":{"resourceType":"MedicationRequest","id":"rx-1","status":"active","intent":"order",
                    "subject":{"reference":"Patient/1001"},"medicationCodeableConcept":{"text":"Amlodipine"},
                    "authoredOn":"2025-06-01","requester":{"reference":"Practitioner/dr-alem"},
                    "dosageInstruction":[{"text":"Once daily","doseAndRate":[{"doseQuantity":{"value":5,"unit":"mg"}}]}],
                    "dispenseRequest":{"numberOfRepeatsAllowed":2}}},
                  {"resource":{"resourceType":"Encounter","id":"enc-1","status":"finished","subject":{"reference":"Patient/1001"},
                    "type":[{"text":"Outpatient follow-up"}],"period":{"start":"2026-01-10T08:30:00+03:00"}}},
                  {"resource":{"resourceType":"Appointment","id":"apt-1","status":"booked",
                    "start":"2030-02-01T09:00:00+03:00","end":"2030-02-01T09:30:00+03:00",
                    "participant":[{"actor":{"reference":"Patient/1001"}},{"actor":{"reference":"Practitioner/dr-alem"}}]}},
                  {"resource":{"resourceType":"Practitioner","id":"dr-alem","name":[{"prefix":["Dr."],"given":["Alem"],"family":"Synthetic"}],
                    "telecom":[{"system":"email","value":"dr.alem@example.test"}]}},
                  {"resource":{"resourceType":"Patient","id":"1001",
                    "identifier":[{"system":"urn:et:fayda","value":"123456789012"},{"system":"https://hospital.example/mrn","value":"MRN-1001"}],
                    "name":[{"use":"official","family":"Bekele","given":["Abebe"]}],"birthDate":"1984-03-12",
                    "telecom":[{"system":"phone","value":"0911 22 33 44"}]}}
                ]}""".formatted(type, conditionStatus);
    }
}
