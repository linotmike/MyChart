package com.MyChart.payments;

import java.math.BigDecimal;

/**
 * A hosted-checkout payment provider. The patient pays on the provider's page; we never see card or wallet
 * details. A payment counts only after {@link #verify(String)} confirms it, whatever a redirect or webhook says.
 */
public interface PaymentGateway {
    /** Short name stored with each payment, such as {@code CHAPA}. */
    String name();

    /** Starts a checkout and returns where to send the patient. */
    Checkout start(CheckoutRequest request);

    /** Asks the provider what happened to this payment. */
    Verification verify(String txRef);

    /** True if this webhook came from the provider. Webhooks only trigger {@link #verify(String)}; they prove nothing. */
    boolean webhookAuthentic(byte[] body, String signature, String altSignature);

    record CheckoutRequest(String txRef, BigDecimal amount, String currency, String email, String firstName,
                           String lastName, String phone, String returnUrl) {
    }

    /** @param sandbox true when the checkout happens inside MyChart for testing, not at a real provider */
    record Checkout(String checkoutUrl, boolean sandbox) {
    }

    enum Outcome { PENDING, SUCCESS, FAILED }

    record Verification(Outcome outcome, BigDecimal amount, String currency, String txRef, String reference) {
        public static Verification pending(String txRef) {
            return new Verification(Outcome.PENDING, null, null, txRef, null);
        }
    }

    class GatewayException extends RuntimeException {
        public GatewayException(String message) {
            super(message);
        }

        public GatewayException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
