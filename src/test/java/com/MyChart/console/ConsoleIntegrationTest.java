package com.MyChart.console;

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
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The hospital administrator's console shows today's work, staff and patients of their own hospital only. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:console-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ConsoleIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @MockitoBean private JavaMailSender mail;

    @Test
    void theAdministratorSeesTodayStaffAndPatientsButNoClinicalActivity() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        RequestPostProcessor platform = account("platform-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        RequestPostProcessor admin = account("admin-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor desk = account("desk-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor otherAdmin = account("other-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor doctor = account("doctor-" + run, AccountRole.PROVIDER, "PROVIDER");
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Console " + run);
        provider.setAccount(accounts.findByEmail("doctor-" + run + "@example.test").orElseThrow());
        String doctorId = providers.saveAndFlush(provider).getId().toString();

        JsonNode hospital = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Synthetic Hospital " + run, "type", "HOSPITAL",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201);
        String org = hospital.get("organizationId").asString();
        String facility = hospital.get("id").asString();
        String otherOrg = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Synthetic Other " + run, "type", "CLINIC",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201).get("organizationId").asString();
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "admin-" + run + "@example.test", "role", "ADMIN"), 201);
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "desk-" + run + "@example.test", "role", "FRONT_DESK"), 201);
        postJson("/api/v1/organizations/" + otherOrg + "/members", platform, Map.of("email", "other-" + run + "@example.test", "role", "ADMIN"), 201);
        postJson("/api/v1/organizations/" + org + "/doctors", admin, Map.of("email", "doctor-" + run + "@example.test", "facilityId", facility), 201);

        // A day's work: register, check in, see the doctor, bill and take cash.
        String patient = postJson("/api/v1/front-desk/" + org + "/patients", desk, Map.of("givenName", "Meseret",
                "familyName", "Console", "dateOfBirth", "1980-01-01", "hospitalNumber", "C-" + run), 201).get("id").asString();
        postJson("/api/v1/front-desk/" + org + "/queue", desk, Map.of("patientId", patient, "facilityId", facility,
                "department", "GENERAL_OPD"), 201);
        String entry = postJson("/api/v1/queue/facilities/" + facility + "/call-next", doctor, Map.of(), 200).get("id").asString();
        mvc.perform(get("/api/v1/patients/" + patient + "/conditions").with(doctor)).andExpect(status().isOk());
        postJson("/api/v1/queue/" + entry + "/done", doctor, Map.of(), 200);
        String today = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).toString();
        String bill = postJson("/api/v1/patients/" + patient + "/bills", desk, Map.of("description", "Consultation", "serviceDate", today,
                "dueDate", today, "amountEtb", "150.00", "facilityId", facility), 201).get("id").asString();
        postJson("/api/v1/patients/" + patient + "/bills/" + bill + "/counter-payments", desk, Map.of("method", "CASH", "amountEtb", "150.00"), 201);

        String base = "/api/v1/organizations/" + org + "/console";
        JsonNode overview = read(mvc.perform(get(base + "/overview").with(admin)).andExpect(status().isOk()));
        assertEquals(1, overview.at("/queue/seen").asInt());
        assertEquals(150.0, overview.at("/money/cash").asDouble());
        assertEquals(1, overview.at("/patients/registeredToday").asInt());
        assertEquals(1, overview.at("/doctors/0/seenToday").asInt());
        assertEquals(1, overview.at("/staff/frontDesk").asInt());

        JsonNode employees = read(mvc.perform(get(base + "/employees").with(admin)).andExpect(status().isOk()));
        JsonNode deskRow = null, doctorRow = null;
        for (JsonNode e : employees) {
            if (e.get("email").asString().startsWith("desk-")) deskRow = e;
            if (e.get("doctor").asBoolean()) doctorRow = e;
        }
        assertEquals(1, deskRow.at("/thisWeek/checkIns").asInt());
        assertEquals(1, deskRow.at("/thisWeek/payments").asInt());
        assertEquals(150.0, deskRow.at("/thisWeek/paymentsEtb").asDouble());
        assertEquals(1, doctorRow.at("/thisWeek/seen").asInt());
        assertEquals("Synthetic Hospital " + run, doctorRow.at("/facilities/0").asString());

        // A doctor's activity shows desk work only, never which records they opened.
        Set<String> allowed = Set.of("SIGN_IN", "SIGN_OUT", "FRONT_DESK_PATIENT_REGISTER", "FRONT_DESK_PATIENT_LINK", "QUEUE_CHECK_IN",
                "QUEUE_CALL", "QUEUE_DONE", "QUEUE_LEFT", "COUNTER_PAYMENT_RECORD", "ORGANIZATION_STAFF_INVITE", "ORGANIZATION_DOCTOR_INVITE",
                "ORGANIZATION_DOCTOR_ADD", "ORGANIZATION_DOCTOR_REMOVE", "ORGANIZATION_MEMBER_ADD", "ORGANIZATION_MEMBER_ROLE",
                "ORGANIZATION_MEMBER_REMOVE");
        JsonNode doctorActivity = read(mvc.perform(get(base + "/employees/" + doctorRow.get("memberId").asString() + "/activity").with(admin)));
        assertTrue(doctorActivity.size() >= 2);
        for (JsonNode item : doctorActivity) assertTrue(allowed.contains(item.get("action").asString()), item.get("action").asString());
        JsonNode deskActivity = read(mvc.perform(get(base + "/employees/" + deskRow.get("memberId").asString() + "/activity").with(admin)));
        assertTrue(deskActivity.toString().contains("COUNTER_PAYMENT_RECORD"));

        JsonNode patients = read(mvc.perform(get(base + "/patients").with(admin)).andExpect(status().isOk()));
        assertEquals(1, patients.size());
        assertEquals("C-" + run, patients.get(0).get("hospitalNumber").asString());
        assertEquals(1, patients.get(0).get("visits").asInt());
        assertEquals(0.0, patients.get(0).get("outstandingEtb").asDouble());

        // Other hospitals' administrators, front desk staff and doctors don't get the console.
        for (RequestPostProcessor someone : new RequestPostProcessor[] {otherAdmin, desk, doctor}) {
            mvc.perform(get(base + "/overview").with(someone)).andExpect(status().isForbidden());
            mvc.perform(get(base + "/patients").with(someone)).andExpect(status().isForbidden());
        }
        assertEquals(doctorId, overview.at("/doctors/0/id").asString());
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
