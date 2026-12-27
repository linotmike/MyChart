package com.MyChart.config;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.utils.PasswordHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Legacy developer demo. Private staging uses the Test Lab's generated credentials instead. */
@Component
@Profile({"local", "staging"})
@ConditionalOnProperty(name = "mychart.demo.seed", havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {
    public static final String PASSWORD = "mychart-demo-password";
    public static final String ADMIN = "admin@demo.et", DOCTOR = "provider@demo.et", STAFF = "staff@demo.et",
            PATIENT = "patient@demo.et";
    private static final Logger logger = LoggerFactory.getLogger(DemoDataSeeder.class);
    private final AccountRepository accounts;
    private final PasswordHasher hasher;
    private final SyntheticClinicFactory factory;
    private final TransactionTemplate transaction;

    public DemoDataSeeder(AccountRepository accounts, PasswordHasher hasher, SyntheticClinicFactory factory,
                          TransactionTemplate transaction) {
        this.accounts = accounts;
        this.hasher = hasher;
        this.factory = factory;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (accounts.findByEmail(DOCTOR).isPresent()) {
            logger.info("Demo clinic already exists; nothing to seed");
            return;
        }
        transaction.executeWithoutResult(status -> {
            if (accounts.findByEmail(ADMIN).isEmpty()) {
                accounts.saveAndFlush(new Account(ADMIN, hasher.hash(PASSWORD), AccountRole.PLATFORM_ADMIN));
            }
            factory.create(new SyntheticClinicFactory.Specification(DOCTOR, STAFF, PATIENT, PASSWORD, null, null, null));
        });
        logger.info("Demo clinic ready. Sign in as {}, {}, {} or {} with password '{}'",
                PATIENT, DOCTOR, STAFF, ADMIN, PASSWORD);
    }
}
