package com.MyChart.frontdesk;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.sms.SmsGateway;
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
import org.springframework.mail.SimpleMailMessage;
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
import java.util.regex.Matcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The front desk invites a patient it registered to MyChart by text or email; the patient opens the account with their date of birth. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:patient-invitation-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "management.health.mail.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PatientInvitationIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @Autowired private PasswordHasher hasher;
    @MockitoBean private JavaMailSender mail;
    @MockitoBean private SmsGateway sms;

    @Test
    void theFrontDeskInvitesAndThePatientOpensTheirAccount() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        when(sms.send(anyString(), anyString())).thenReturn("SMS-1");
        RequestPostProcessor platform = account("platform-" + run, AccountRole.PLATFORM_ADMIN, "PLATFORM_ADMIN");
        RequestPostProcessor desk = account("desk-" + run, AccountRole.STAFF, "STAFF");
        RequestPostProcessor doctor = account("doctor-" + run, AccountRole.PROVIDER, "PROVIDER");
        Provider provider = new Provider();
        provider.setDisplayName("Dr. Invite " + run);
        provider.setAccount(accounts.findByEmail("doctor-" + run + "@example.test").orElseThrow());
        providers.saveAndFlush(provider);

        JsonNode hospital = postJson("/api/v1/admin/facilities", platform, Map.of("name", "Invite Hospital " + run, "type", "HOSPITAL",
                "ownership", "PRIVATE", "region", "Addis Ababa", "city", "Addis Ababa"), 201);
        String org = hospital.get("organizationId").asText();
        postJson("/api/v1/organizations/" + org + "/members", platform, Map.of("email", "desk-" + run + "@example.test", "role", "FRONT_DESK"), 201);
        String deskBase = "/api/v1/front-desk/" + org;

        // Dates of birth in the future, today or before 1900 are refused.
        String today = LocalDate.now(ZoneId.of("Africa/Addis_Ababa")).toString();
        for (String bad : new String[] {today, LocalDate.parse(today).plusDays(3).toString(), "1899-12-31"}) {
            postJson(deskBase + "/patients", desk, Map.of("givenName", "Bad", "familyName", "Date", "dateOfBirth", bad), 400);
        }
        String patient = postJson(deskBase + "/patients", desk, Map.of("givenName", "Hiwot", "familyName", "Invite" + run,
                "dateOfBirth", "1990-02-02", "phoneNumber", "0911" + (100000 + new java.util.Random().nextInt(899999))), 201).get("id").asText();

        // By text: the link goes straight to the SMS provider.
        JsonNode sent = postJson(deskBase + "/patients/" + patient + "/invitation", desk, Map.of("channel", "SMS"), 201);
        assertTrue(sent.get("sentTo").asText().startsWith("phone ending "));
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(sms).send(anyString(), text.capture());
        String smsToken = token(text.getValue());
        assertEquals("SMS", read(mvc.perform(get(deskBase + "/patients/" + patient).with(desk))).at("/invitation/channel").asText());

        JsonNode preview = anonymous("/api/v1/patient-invitations/preview", Map.of("token", smsToken), 200);
        assertEquals("Invite Hospital " + run, preview.get("hospital").asText());
        assertEquals("Hiwot", preview.get("firstName").asText());
        assertFalse(preview.get("emailFixed").asBoolean());

        // Five wrong dates of birth end the invitation.
        Map<String, Object> wrong = Map.of("token", smsToken, "email", "hiwot-" + run + "@example.test",
                "password", "a-long-patient-password", "dateOfBirth", "1991-02-02");
        for (int i = 0; i < 5; i++) anonymous("/api/v1/patient-invitations/accept", wrong, 400);
        anonymous("/api/v1/patient-invitations/accept", Map.of("token", smsToken, "email", "hiwot-" + run + "@example.test",
                "password", "a-long-patient-password", "dateOfBirth", "1990-02-02"), 400);

        // By email: the same address must be used; a new invitation replaces the old one.
        String address = "hiwot-" + run + "@example.test";
        postJson(deskBase + "/patients/" + patient + "/invitation", desk, Map.of("channel", "EMAIL", "email", address.toUpperCase()), 201);
        ArgumentCaptor<SimpleMailMessage> mails = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(mails.capture());
        String emailToken = token(mails.getValue().getText());
        assertEquals(address, mails.getValue().getTo()[0]);
        assertTrue(anonymous("/api/v1/patient-invitations/preview", Map.of("token", emailToken), 200).get("emailFixed").asBoolean());
        anonymous("/api/v1/patient-invitations/accept", Map.of("token", emailToken, "email", "someone-else-" + run + "@example.test",
                "password", "a-long-patient-password", "dateOfBirth", "1990-02-02"), 400);
        mvc.perform(json(post("/api/v1/patient-invitations/accept"), Map.of("token", emailToken, "email", address,
                "password", "a-long-patient-password", "dateOfBirth", "1990-02-02"))).andExpect(status().isNoContent());

        Account opened = accounts.findByEmail(address).orElseThrow();
        assertEquals(AccountRole.PATIENT, opened.getRole());
        assertTrue(read(mvc.perform(get(deskBase + "/patients/" + patient).with(desk))).at("/patient/hasMyChartAccount").asBoolean());
        anonymous("/api/v1/patient-invitations/accept", Map.of("token", emailToken, "email", address,
                "password", "a-long-patient-password", "dateOfBirth", "1990-02-02"), 400);
        postJson(deskBase + "/patients/" + patient + "/invitation", desk, Map.of("channel", "SMS"), 409);

        // Only the hospital's front desk invites.
        String other = postJson(deskBase + "/patients", desk, Map.of("givenName", "Other", "familyName", "Invite" + run,
                "dateOfBirth", "1980-01-01"), 201).get("id").asText();
        postJson(deskBase + "/patients/" + other + "/invitation", doctor, Map.of("channel", "EMAIL", "email", "x-" + run + "@example.test"), 403);
        postJson(deskBase + "/patients/" + other + "/invitation", desk, Map.of("channel", "SMS"), 400);
    }

    private static String token(String text) {
        Matcher m = java.util.regex.Pattern.compile("#join=([A-Za-z0-9_-]{43})").matcher(text);
        assertTrue(m.find(), text);
        return m.group(1);
    }

    private JsonNode anonymous(String path, Object body, int expected) throws Exception {
        return read(mvc.perform(json(post(path), body)).andExpect(status().is(expected)));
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
