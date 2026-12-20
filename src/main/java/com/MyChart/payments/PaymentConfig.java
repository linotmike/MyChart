package com.MyChart.payments;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chooses the payment provider: {@code mychart.payments.provider=chapa} for real payments, or {@code sandbox}
 * (the default) for development and tests.
 */
@Configuration
public class PaymentConfig {
    @Bean
    public PaymentGateway paymentGateway(@Value("${mychart.payments.provider:sandbox}") String provider,
                                         @Value("${mychart.payments.chapa.base-url:https://api.chapa.co/v1}") String baseUrl,
                                         @Value("${mychart.payments.chapa.secret-key:}") String secretKey,
                                         @Value("${mychart.payments.chapa.webhook-secret:}") String webhookSecret) {
        return switch (provider.trim().toLowerCase()) {
            case "chapa" -> new ChapaGateway(baseUrl, secretKey, webhookSecret);
            case "sandbox" -> new SandboxGateway();
            default -> throw new IllegalStateException("Unknown payment provider: " + provider);
        };
    }
}
