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
/**
 * Creates the first platform administrator from {@code MYCHART_BOOTSTRAP_EMAIL} and {@code MYCHART_BOOTSTRAP_PASSWORD},
 * if no administrator exists yet. Remove both variables once the administrator has signed in.
 */
@Profile({"local", "staging", "prod"})
public class AccountBootstrap implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(AccountBootstrap.class);
    private final AccountService accountService;
    private final String email;
    private final String password;

    public AccountBootstrap(
            AccountService accountService,
            @Value("${MYCHART_BOOTSTRAP_EMAIL:}") String email,
            @Value("${MYCHART_BOOTSTRAP_PASSWORD:}") String password
    ) {
        this.accountService = accountService;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isEmpty() && password.isEmpty()) {
            return;
        }
        if (email.isBlank() || password.isBlank()) {
            throw new IllegalStateException("Both bootstrap email and password must be supplied");
        }
        accountService.provisionPlatformAdministrator(email, password);
        logger.info("Initial platform administrator ready; remove the bootstrap environment variables");
    }
}
