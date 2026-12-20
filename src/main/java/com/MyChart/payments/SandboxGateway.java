package com.MyChart.payments;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A pretend payment provider for development and automated tests. Checkout happens on a test screen inside
 * MyChart, where the tester chooses whether the payment succeeds. Never enabled in production.
 */
public class SandboxGateway implements PaymentGateway {
    private record Started(BigDecimal amount, String currency) {
    }

    private final Map<String, Started> started = new ConcurrentHashMap<>();
    private final Map<String, Outcome> outcomes = new ConcurrentHashMap<>();

    @Override
    public String name() {
        return "SANDBOX";
    }

    @Override
    public Checkout start(CheckoutRequest request) {
        started.put(request.txRef(), new Started(request.amount(), request.currency()));
        return new Checkout(request.returnUrl(), true);
    }

    /** The tester's choice on the test checkout screen. */
    public void complete(String txRef, boolean success) {
        if (!started.containsKey(txRef)) throw new GatewayException("Unknown sandbox payment");
        outcomes.putIfAbsent(txRef, success ? Outcome.SUCCESS : Outcome.FAILED);
    }

    @Override
    public Verification verify(String txRef) {
        Started payment = started.get(txRef);
        Outcome outcome = outcomes.get(txRef);
        if (payment == null || outcome == null) return Verification.pending(txRef);
        return new Verification(outcome, payment.amount(), payment.currency(), txRef, "SANDBOX-" + txRef);
    }

    @Override
    public boolean webhookAuthentic(byte[] body, String signature, String altSignature) {
        return false;
    }
}
