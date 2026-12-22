package com.MyChart.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Staging serves the app (unlike other non-local profiles), with production's security and the payment sandbox. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:staging-profile-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "mychart.frontend-url=https://staging.example.test", "mychart.payments.provider=sandbox",
        "mychart.jobs.enabled=false", "mychart.two-step.key=c3ludGhldGljLXR3by1zdGVwLWtleS0zMi1ieXRlcyE="
})
@AutoConfigureMockMvc
@ActiveProfiles("staging")
class StagingProfileTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private JavaMailSender mail;

    @Test
    void stagingServesTheApiButNotTheApiDocsOrUnsignedData() throws Exception {
        mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andExpect(jsonPath("$.token").exists());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/patients")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v3/api-docs")).andExpect(status().is4xxClientError());
        mvc.perform(get("/fhir/r4/metadata")).andExpect(status().isOk());
    }

    @Test
    void stagingExposesValidatedPatientSearchAndReviewQueueRoutes() throws Exception {
        mvc.perform(get("/api/v1/patients").param("page", "-1")
                .with(user("provider@example.test").roles("PROVIDER")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/dashboard/providers/{providerId}/review-items", UUID.randomUUID())
                .param("page", "-1").with(user("provider@example.test").roles("PROVIDER")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/dashboard/providers/{providerId}", UUID.randomUUID())
                .with(user("patient@example.test").roles("PATIENT")))
                .andExpect(status().isForbidden());
    }
}
