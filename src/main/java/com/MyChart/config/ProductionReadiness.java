package com.MyChart.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Stops a production server from starting with settings that are only safe for development, such as the payment
 * sandbox, which would let anyone mark a bill paid.
 *
 * <p>Runs before any other bean is created (it is a bean factory post-processor), so the reason is the first thing
 * in the log, not a database or mail error.
 */
@Component
@Profile("prod")
public class ProductionReadiness implements BeanFactoryPostProcessor, EnvironmentAware {
    private static final Logger logger = LoggerFactory.getLogger(ProductionReadiness.class);
    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        List<String> warnings = new ArrayList<>();
        List<String> problems = problems(environment::getProperty, warnings);
        warnings.forEach(warning -> logger.warn("Production setting: {}", warning));
        if (!problems.isEmpty()) {
            throw new IllegalStateException("MyChart cannot start in production:\n - " + String.join("\n - ", problems));
        }
    }

    interface Settings {
        String get(String key);
    }

    /** Settings that must be fixed before starting. Settings worth a second look are added to {@code warnings}. */
    static List<String> problems(Settings settings, List<String> warnings) {
        List<String> problems = new ArrayList<>();
        String payments = value(settings, "mychart.payments.provider");
        if (!payments.equalsIgnoreCase("chapa")) {
            problems.add("Set MYCHART_PAYMENTS_PROVIDER=chapa. The payment sandbox lets anyone mark a bill paid.");
        } else {
            if (value(settings, "mychart.payments.chapa.secret-key").isBlank()) problems.add("Set CHAPA_SECRET_KEY.");
            if (value(settings, "mychart.payments.chapa.webhook-secret").isBlank()) {
                problems.add("Set CHAPA_WEBHOOK_SECRET to the secret configured in the Chapa dashboard.");
            }
            if (value(settings, "mychart.payments.chapa.secret-key").startsWith("CHASECK_TEST")) {
                warnings.add("CHAPA_SECRET_KEY is a Chapa test key: no real money will move.");
            }
        }
        if (!value(settings, "mychart.frontend-url").startsWith("https://")) {
            problems.add("Set MYCHART_FRONTEND_URL to the https:// address patients use.");
        }
        if (value(settings, "spring.mail.host").isBlank() || value(settings, "mychart.mail.from").isBlank()) {
            problems.add("Set MYCHART_SMTP_HOST and MYCHART_MAIL_FROM. Invitations and password resets need email.");
        }
        String twoStepKey = value(settings, "mychart.two-step.key");
        if (twoStepKey.isBlank()) {
            problems.add("Set MYCHART_TWO_STEP_KEY to 32 random bytes, Base64 encoded (openssl rand -base64 32). "
                    + "It encrypts two-step sign-in secrets.");
        } else if (!isAesKey(twoStepKey)) {
            problems.add("MYCHART_TWO_STEP_KEY must be 32 bytes, Base64 encoded (openssl rand -base64 32).");
        }
        if (value(settings, "mychart.two-step.required-roles").isBlank()) {
            warnings.add("MYCHART_TWO_STEP_REQUIRED_ROLES is empty: clinic staff can sign in with a password alone.");
        }
        if (value(settings, "mychart.sms.provider").equalsIgnoreCase("log")) {
            warnings.add("MYCHART_SMS_PROVIDER is 'log': text reminders are recorded but not sent.");
        }
        return problems;
    }

    private static boolean isAesKey(String encoded) {
        try {
            return java.util.Base64.getDecoder().decode(encoded).length == 32;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String value(Settings settings, String key) {
        String found = settings.get(key);
        return found == null ? "" : found.trim();
    }
}
