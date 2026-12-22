package com.MyChart.config;

import com.MyChart.services.SmsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Background jobs. Turn them off with {@code mychart.jobs.enabled=false}, for example in tests or on all but
 * one server instance.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "mychart.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class JobsConfig {
    private static final Logger logger = LoggerFactory.getLogger(JobsConfig.class);
    private final SmsService sms;
    private final com.MyChart.services.BillingService billing;

    public JobsConfig(SmsService sms, com.MyChart.services.BillingService billing) {
        this.sms = sms;
        this.billing = billing;
    }

    /**
     * Asks the payment gateway about payments still pending after a couple of minutes (the patient closed the tab,
     * a webhook was lost) and about recently replaced checkouts, in case one was paid late.
     */
    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "${mychart.jobs.payment-check-delay:PT5M}")
    public void reconcilePayments() {
        var due = billing.dueForCheck(50);
        for (String txRef : due) {
            try {
                billing.reconcile(txRef);
            } catch (RuntimeException failure) {
                logger.warn("Payment {} could not be reconciled: {}", txRef, failure.getMessage());
            }
        }
        if (!due.isEmpty()) logger.info("Checked {} unsettled payments with the gateway", due.size());
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT10M")
    public void appointmentReminders() {
        int queued = sms.queueReminders();
        if (queued > 0) logger.info("Queued {} appointment reminders", queued);
    }

    @Scheduled(initialDelayString = "${mychart.jobs.sms-initial-delay:PT20S}", fixedDelayString = "${mychart.jobs.sms-delay:PT30S}")
    public void sendTexts() {
        sms.dispatch();
    }
}
