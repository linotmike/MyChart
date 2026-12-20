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
    private final SmsService sms;

    public Notifier(EmailService email, SmsService sms) {
        this.email = email;
        this.sms = sms;
    }

    /** Tells a patient something is waiting: by email if they have an account, and by text if they agreed to texts. */
    public void patient(com.MyChart.models.Patient patient, String subject, String headline, String page) {
        var account = patient.getAccount();
        if (account != null) afterCommit(account.getEmail(), subject, headline, page);
        sms.notice(patient, headline);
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
