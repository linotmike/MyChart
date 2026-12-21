package com.MyChart.sms;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** {@code mychart.sms.provider}: {@code log} (default, sends nothing) or {@code afromessage}. */
@Configuration
public class SmsConfig {
    @Bean
    public SmsGateway smsGateway(@Value("${mychart.sms.provider:log}") String provider,
                                 @Value("${mychart.sms.afromessage.base-url:https://api.afromessage.com}") String baseUrl,
                                 @Value("${mychart.sms.afromessage.token:}") String token,
                                 @Value("${mychart.sms.afromessage.identifier-id:}") String identifierId,
                                 @Value("${mychart.sms.afromessage.sender:}") String sender) {
        return switch (provider.trim().toLowerCase()) {
            case "afromessage" -> new AfroMessageGateway(baseUrl, token, identifierId, sender);
            case "log" -> new LogSmsGateway();
            default -> throw new IllegalStateException("Unknown SMS provider: " + provider);
        };
    }
}
