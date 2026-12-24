package com.MyChart.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Provider;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.ProviderRepository;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** The production profile serves the API with security headers and health probes. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:prod-profile-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;INIT=CREATE USER IF NOT EXISTS sa PASSWORD '' ADMIN",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.liquibase.user=migration", "spring.liquibase.password=",
        "MYCHART_BOOTSTRAP_EMAIL=", "MYCHART_BOOTSTRAP_PASSWORD=",
        "spring.mail.host=smtp.example.test", "mychart.mail.from=sender@example.test",
        "mychart.frontend-url=https://mychart.example.test",
        "mychart.payments.provider=chapa", "mychart.payments.chapa.secret-key=CHASECK-live-synthetic",
        "mychart.sms.provider=afromessage",
        "mychart.payments.chapa.webhook-secret=synthetic-webhook-secret", "mychart.jobs.enabled=false",
        "mychart.two-step.key=c3ludGhldGljLXR3by1zdGVwLWtleS0zMi1ieXRlcyE="
})
@AutoConfigureMockMvc
@ActiveProfiles("prod")
class ProductionProfileTest {
    @Autowired private MockMvc mvc;
    @Autowired private AccountRepository accounts;
    @Autowired private ProviderRepository providers;
    @MockitoBean private JavaMailSender mail;
    @MockitoBean private com.MyChart.sms.SmsGateway sms;

    @Test
    void theApiAnswersWithSecurityHeaders() throws Exception {
        mvc.perform(get("/api/v1/auth/csrf").secure(true)).andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Strict-Transport-Security", containsString("max-age=31536000")))
                .andExpect(header().string("Permissions-Policy", containsString("camera=()")));
        mvc.perform(post("/api/v1/auth/login").secure(true).with(csrf()).param("email", "nobody@example.test")
                .param("password", "synthetic wrong password")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/patients").secure(true)).andExpect(status().isUnauthorized());
    }

    @Test
    void approvedDoctorsCanUseTheDashboardInProduction() throws Exception {
        Account account = accounts.saveAndFlush(new Account("dashboard@example.test", "unused-synthetic-hash", AccountRole.PROVIDER));
        Provider provider = new Provider();
        provider.setAccount(account);
        provider.setDisplayName("Synthetic doctor");
        providers.saveAndFlush(provider);
        String base = "/api/v1/dashboard/providers/" + provider.getId();
        mvc.perform(get(base).secure(true).with(user(account.getEmail()).roles("PROVIDER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.timeZone").value("Africa/Addis_Ababa"));
        mvc.perform(get(base + "/review-items").secure(true).with(user(account.getEmail()).roles("PROVIDER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get(base).secure(true)).andExpect(status().isUnauthorized());
    }

    @Test
    void healthProbesAreOpenAndRevealNoDetails() throws Exception {
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(content -> {
                    String body = content.getResponse().getContentAsString();
                    if (body.contains("components") || body.contains("db")) throw new AssertionError("Health shows details: " + body);
                });
        mvc.perform(get("/actuator/env")).andExpect(status().is4xxClientError());
        mvc.perform(get("/v3/api-docs")).andExpect(status().is4xxClientError());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().is4xxClientError());
    }
}
