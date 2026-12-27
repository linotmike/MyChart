package com.MyChart.config;

import com.MyChart.services.AccountService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@org.springframework.core.annotation.Order(0)
/**
 * Creates the first platform administrator from {@code MYCHART_BOOTSTRAP_EMAIL} and {@code MYCHART_BOOTSTRAP_PASSWORD},
 * and optionally a co-founder on the same empty-database start. Clear bootstrap variables after MFA enrollment.
 */
@Profile({"local", "staging", "prod"})
public class AccountBootstrap implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(AccountBootstrap.class);
    private final AccountService accountService;
    private final String email;
    private final String password;
    private final String cofounderEmail;
    private final String cofounderPassword;

    public AccountBootstrap(
            AccountService accountService,
            @Value("${MYCHART_BOOTSTRAP_EMAIL:}") String email,
            @Value("${MYCHART_BOOTSTRAP_PASSWORD:}") String password,
            @Value("${MYCHART_BOOTSTRAP_COFOUNDER_EMAIL:}") String cofounderEmail,
            @Value("${MYCHART_BOOTSTRAP_COFOUNDER_PASSWORD:}") String cofounderPassword
    ) {
        this.accountService = accountService;
        this.email = email;
        this.password = password;
        this.cofounderEmail = cofounderEmail;
        this.cofounderPassword = cofounderPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isEmpty() && password.isEmpty() && cofounderEmail.isEmpty() && cofounderPassword.isEmpty()) {
            return;
        }
        if (email.isBlank() || password.isBlank()) {
            throw new IllegalStateException("Both bootstrap email and password must be supplied");
        }
        if (cofounderEmail.isEmpty() && cofounderPassword.isEmpty()) {
            accountService.provisionPlatformAdministrator(email, password);
        } else {
            if (cofounderEmail.isBlank() || cofounderPassword.isBlank()) {
                throw new IllegalStateException("Both co-founder bootstrap email and password must be supplied");
            }
            accountService.provisionPlatformAdministrators(email, password, cofounderEmail, cofounderPassword);
        }
        logger.info("Initial platform administrator ready; remove the bootstrap environment variables");
    }
}
