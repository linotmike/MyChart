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
        return settings;
    }

    @Test
    void aCompleteConfigurationStarts() {
        List<String> warnings = new ArrayList<>();
        assertEquals(List.of(), ProductionReadiness.problems(ready()::get, warnings));
        assertEquals(List.of(), warnings);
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
    void chapaNeedsItsWebhookSecretAndTestKeysAndLogTextsOnlyWarn() {
        Map<String, String> settings = ready();
        settings.remove("mychart.payments.chapa.webhook-secret");
        settings.put("mychart.payments.chapa.secret-key", "CHASECK_TEST-synthetic");
        settings.put("mychart.sms.provider", "log");
        List<String> warnings = new ArrayList<>();
        List<String> problems = ProductionReadiness.problems(settings::get, warnings);
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("CHAPA_WEBHOOK_SECRET"));
        assertEquals(2, warnings.size());
    }

    @Test
    void twoStepNeedsAProperKeyAndWarnsWhenNoRoleRequiresIt() {
        Map<String, String> settings = ready();
        settings.put("mychart.two-step.key", "too-short");
        settings.put("mychart.two-step.required-roles", "");
        List<String> warnings = new ArrayList<>();
        List<String> problems = ProductionReadiness.problems(settings::get, warnings);
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("MYCHART_TWO_STEP_KEY"));
        assertTrue(warnings.get(0).contains("MYCHART_TWO_STEP_REQUIRED_ROLES"));
        settings.remove("mychart.two-step.key");
        assertTrue(ProductionReadiness.problems(settings::get, new ArrayList<>()).get(0).contains("openssl"));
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
