package com.MyChart.config;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductionReadinessTest {
    private static Map<String, String> ready() {
        Map<String, String> settings = new HashMap<>();
        settings.put("mychart.payments.provider", "chapa");
        settings.put("mychart.payments.chapa.secret-key", "CHASECK-live-synthetic");
        settings.put("mychart.payments.chapa.webhook-secret", "synthetic-webhook-secret");
        settings.put("mychart.frontend-url", "https://mychart.example.et");
        settings.put("spring.mail.host", "smtp.example.et");
        settings.put("mychart.mail.from", "no-reply@example.et");
        settings.put("mychart.sms.provider", "afromessage");
        settings.put("mychart.two-step.key", "c3ludGhldGljLXR3by1zdGVwLWtleS0zMi1ieXRlcyE=");
        settings.put("mychart.two-step.required-roles", "PROVIDER,STAFF,PLATFORM_ADMIN");
        settings.put("spring.datasource.username", "mychart_app");
        settings.put("spring.liquibase.user", "mychart_owner");
        return settings;
    }

    @Test
    void aCompleteConfigurationStarts() {
        List<String> warnings = new ArrayList<>();
        assertEquals(List.of(), ProductionReadiness.problems(ready()::get, warnings));
        assertEquals(List.of(), warnings);
    }

    @Test
    void testLabCannotBeEnabledInProduction() {
        Map<String, String> settings = ready();
        settings.put("mychart.test-lab.enabled", "true");
        assertTrue(ProductionReadiness.problems(settings::get, new ArrayList<>()).getFirst()
                .contains("MYCHART_TEST_LAB_ENABLED"));
        assertEquals(List.of(), ProductionReadiness.problems(settings::get, new ArrayList<>(), true));
        var environment = new org.springframework.mock.env.MockEnvironment().withProperty("mychart.test-lab.enabled", "true");
        ready().forEach(environment::setProperty);
        environment.setActiveProfiles("staging", "prod");
        var readiness = new ProductionReadiness();
        readiness.setEnvironment(environment);
        assertTrue(org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> readiness.postProcessBeanFactory(new org.springframework.beans.factory.support.DefaultListableBeanFactory()))
                .getMessage().contains("staging alone"));
    }

    @Test
    void thePaymentSandboxPlainHttpAndMissingEmailAreRefused() {
        Map<String, String> settings = ready();
        settings.put("mychart.payments.provider", "sandbox");
        settings.put("mychart.frontend-url", "http://mychart.example.et");
        settings.remove("spring.mail.host");
        List<String> problems = ProductionReadiness.problems(settings::get, new ArrayList<>());
        assertEquals(3, problems.size());
        assertTrue(problems.get(0).contains("sandbox"));
    }

    @Test
    void productionRejectsTestPaymentsAndLogTextsButStagingWarns() {
        Map<String, String> settings = ready();
        settings.remove("mychart.payments.chapa.webhook-secret");
        settings.put("mychart.payments.chapa.secret-key", "CHASECK_TEST-synthetic");
        settings.put("mychart.sms.provider", "log");
        List<String> warnings = new ArrayList<>();
        List<String> problems = ProductionReadiness.problems(settings::get, warnings);
        assertEquals(3, problems.size());
        assertTrue(problems.get(0).contains("CHAPA_WEBHOOK_SECRET"));
        assertEquals(List.of(), warnings);
        warnings.clear();
        assertEquals(1, ProductionReadiness.problems(settings::get, warnings, true).size());
        assertEquals(2, warnings.size());
    }

    @Test
    void twoStepNeedsAProperKeyAndAllPrivilegedRoles() {
        Map<String, String> settings = ready();
        settings.put("mychart.two-step.key", "too-short");
        settings.put("mychart.two-step.required-roles", "");
        List<String> warnings = new ArrayList<>();
        List<String> problems = ProductionReadiness.problems(settings::get, warnings);
        assertEquals(2, problems.size());
        assertTrue(problems.get(0).contains("MYCHART_TWO_STEP_KEY"));
        assertTrue(problems.get(1).contains("MYCHART_TWO_STEP_REQUIRED_ROLES"));
        assertEquals(List.of(), warnings);
        settings.remove("mychart.two-step.key");
        assertTrue(ProductionReadiness.problems(settings::get, new ArrayList<>()).get(0).contains("openssl"));
        settings = ready();
        settings.put("mychart.two-step.required-roles", "PROVIDER,PLATFORM_ADMIN");
        assertEquals(1, ProductionReadiness.problems(settings::get, new ArrayList<>(), true).size());
    }

    @Test
    void productionRequiresSeparateMigrationCredentials() {
        Map<String, String> settings = ready();
        settings.put("spring.liquibase.user", "mychart_app");
        List<String> problems = ProductionReadiness.problems(settings::get, new ArrayList<>());
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("separate database account"));
        List<String> warnings = new ArrayList<>();
        assertEquals(List.of(), ProductionReadiness.problems(settings::get, warnings, true));
        assertEquals(1, warnings.size());
        settings.remove("spring.liquibase.user");
        assertEquals(1, ProductionReadiness.problems(settings::get, new ArrayList<>()).size());
    }

    @Test
    void stagingAllowsTheSandboxAndDemoClinicThatProductionRefuses() {
        Map<String, String> settings = ready();
        settings.put("mychart.payments.provider", "sandbox");
        settings.put("mychart.demo.seed", "true");
        List<String> prodProblems = ProductionReadiness.problems(settings::get, new ArrayList<>(), false);
        assertEquals(2, prodProblems.size());
        assertTrue(prodProblems.get(1).contains("MYCHART_DEMO_SEED"));
        List<String> warnings = new ArrayList<>();
        assertEquals(List.of(), ProductionReadiness.problems(settings::get, warnings, true));
        assertEquals(2, warnings.size());
        // Everything else is as strict as production.
        settings.put("mychart.frontend-url", "http://staging.example.et");
        settings.remove("mychart.two-step.key");
        assertEquals(2, ProductionReadiness.problems(settings::get, new ArrayList<>(), true).size());
    }
}
