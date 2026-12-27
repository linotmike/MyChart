package com.MyChart.testlab;

import com.MyChart.models.AccountRole;
import com.MyChart.repositories.AccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import java.util.List;

@Component
@Order(10)
@Profile("staging & !prod & !local")
@ConditionalOnProperty(name = {"mychart.test-lab.enabled", "mychart.test-lab.seed-on-start"}, havingValue = "true")
public class TestLabStarter implements ApplicationRunner {
    private static final Logger logger = LoggerFactory.getLogger(TestLabStarter.class);
    private final TestLabService lab;
    private final AccountRepository accounts;

    public TestLabStarter(TestLabService lab, AccountRepository accounts) {
        this.lab = lab;
        this.accounts = accounts;
    }

    @Override
    public void run(ApplicationArguments args) {
        var administrator = accounts.findFirstByRoleAndEnabledTrueOrderByEmailAsc(AccountRole.PLATFORM_ADMIN)
                .orElseThrow(() -> new IllegalStateException("Starter data needs an enabled platform administrator. "
                        + "Configure MYCHART_BOOTSTRAP_EMAIL and MYCHART_BOOTSTRAP_PASSWORD for first start."));
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(administrator.getEmail(), null,
                List.of(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN"))));
        SecurityContextHolder.setContext(context);
        try {
            var clinic = lab.initialize();
            logger.info("Synthetic clinic generation {} ready. View generated logins in the staging Test Lab.",
                    clinic.generation());
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
