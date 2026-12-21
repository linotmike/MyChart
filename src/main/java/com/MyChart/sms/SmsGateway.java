package com.MyChart.sms;

/** Sends one text message. Implementations throw {@link SmsException} when the provider refuses or cannot be reached. */
public interface SmsGateway {
    /** @param to E.164, such as +251911234567 @return the provider's message id */
    String send(String to, String text);

    class SmsException extends RuntimeException {
        public SmsException(String message) {
            super(message);
        }

        public SmsException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
