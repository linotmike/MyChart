package com.MyChart.services;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Sends content-free email alerts once the change they describe is committed. A failed email never undoes the change. */
@Component
public class Notifier {
    private static final Logger logger = LoggerFactory.getLogger(Notifier.class);
    private final EmailService email;

    public Notifier(EmailService email) {
        this.email = email;
    }

    public void afterCommit(String to, String subject, String headline) {
        afterCommit(to, subject, headline, "");
    }

    public void afterCommit(String to, String subject, String headline, String page) {
        if (to == null || to.isBlank()) return;
        Runnable send = () -> {
            try {
                email.sendNotice(to, subject, headline, page);
            } catch (RuntimeException failure) {
                logger.warn("Notice email could not be sent: {}", failure.getMessage());
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send.run();
            }
        });
    }
}
