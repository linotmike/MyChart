package com.MyChart.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.Clock;
import java.time.ZoneId;

/**
 * Judges {@code @Past}, {@code @PastOrPresent} and {@code @Future} on dates by the clinic's calendar, not the
 * server's. The server runs in UTC, so from 9 pm in Addis Ababa "today" would otherwise count as the future.
 */
@Configuration
public class ValidationConfig {
    @Bean
    public LocalValidatorFactoryBean validator(@Value("${mychart.scheduling.time-zone:Africa/Addis_Ababa}") String zone) {
        Clock clinicClock = Clock.system(ZoneId.of(zone));
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.setConfigurationInitializer(configuration -> configuration.clockProvider(() -> clinicClock));
        return validator;
    }
}
