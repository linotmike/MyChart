package com.MyChart.sms;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/** Development and test stand-in: records that a text would have been sent, without the number or the text. */
public class LogSmsGateway implements SmsGateway {
    private static final Logger logger = LoggerFactory.getLogger(LogSmsGateway.class);

    @Override
    public String send(String to, String text) {
        String id = "LOG-" + UUID.randomUUID();
        logger.info("Text message {} not sent: the log SMS gateway is active ({} characters)", id, text.length());
        return id;
    }
}
