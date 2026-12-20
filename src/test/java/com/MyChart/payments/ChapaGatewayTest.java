package com.MyChart.payments;

import com.MyChart.payments.PaymentGateway.CheckoutRequest;
import com.MyChart.payments.PaymentGateway.Outcome;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the Chapa client against a local stand-in for Chapa's API. */
class ChapaGatewayTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<JsonNode> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuth = new AtomicReference<>();
    private final AtomicReference<String> verifyReply = new AtomicReference<>("{}");
    private HttpServer server;
    private ChapaGateway gateway;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/transaction/initialize", exchange -> {
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastBody.set(mapper.readTree(exchange.getRequestBody()));
            reply(exchange, 200, "{\"message\":\"Hosted Link\",\"status\":\"success\",\"data\":{\"checkout_url\":\"https://checkout.chapa.co/checkout/payment/abc\"}}");
        });
        server.createContext("/v1/transaction/verify/", exchange -> reply(exchange, 200, verifyReply.get()));
        server.start();
        gateway = new ChapaGateway("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "CHASECK_TEST-synthetic", "synthetic-webhook-secret");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void startsAHostedCheckoutWithTheBillAmountAndALocalPhoneNumber() {
        var checkout = gateway.start(new CheckoutRequest("MC-ABCDEFGHJKLMNPQRSTUV", new BigDecimal("1450.00"), "ETB",
                "patient@example.test", "Synthetic", "Patient", "+251911234567", "https://app.example.test/#billing"));
        assertEquals("https://checkout.chapa.co/checkout/payment/abc", checkout.checkoutUrl());
        assertFalse(checkout.sandbox());
        assertEquals("Bearer CHASECK_TEST-synthetic", lastAuth.get());
        JsonNode body = lastBody.get();
        assertEquals("1450.00", body.path("amount").asText());
        assertEquals("ETB", body.path("currency").asText());
        assertEquals("MC-ABCDEFGHJKLMNPQRSTUV", body.path("tx_ref").asText());
        assertEquals("0911234567", body.path("phone_number").asText());
        assertTrue(body.path("customization").path("title").asText().length() <= 16);
    }

    @Test
    void readsTheVerifyAnswer() {
        verifyReply.set("{\"message\":\"Payment details\",\"status\":\"success\",\"data\":{\"amount\":1450,\"currency\":\"ETB\","
                + "\"status\":\"success\",\"tx_ref\":\"MC-ABCDEFGHJKLMNPQRSTUV\",\"reference\":\"APfE5Yy0R9\"}}");
        var verified = gateway.verify("MC-ABCDEFGHJKLMNPQRSTUV");
        assertEquals(Outcome.SUCCESS, verified.outcome());
        assertEquals(0, new BigDecimal("1450.00").compareTo(verified.amount()));
        assertEquals("APfE5Yy0R9", verified.reference());

        verifyReply.set("{\"status\":\"success\",\"data\":{\"status\":\"pending\",\"tx_ref\":\"MC-ABCDEFGHJKLMNPQRSTUV\"}}");
        assertEquals(Outcome.PENDING, gateway.verify("MC-ABCDEFGHJKLMNPQRSTUV").outcome());
        verifyReply.set("{\"status\":\"failed\",\"message\":\"Invalid transaction or Transaction not found\",\"data\":null}");
        assertEquals(Outcome.PENDING, gateway.verify("MC-ABCDEFGHJKLMNPQRSTUV").outcome());
    }

    @Test
    void acceptsOnlyWebhooksSignedWithTheSecret() throws Exception {
        byte[] body = "{\"event\":\"charge.success\",\"tx_ref\":\"MC-ABCDEFGHJKLMNPQRSTUV\"}".getBytes(StandardCharsets.UTF_8);
        String good = hmac("synthetic-webhook-secret", body);
        assertTrue(gateway.webhookAuthentic(body, null, good));
        assertTrue(gateway.webhookAuthentic(body, good.toUpperCase(), null));
        assertFalse(gateway.webhookAuthentic(body, null, hmac("wrong-secret", body)));
        assertFalse(gateway.webhookAuthentic(body, null, null));
        assertFalse(new ChapaGateway("http://127.0.0.1:1/v1", "CHASECK_TEST-x", "").webhookAuthentic(body, good, good));
    }

    @Test
    void onlyEthiopianMobileNumbersAreSent() {
        assertEquals("0911234567", ChapaGateway.localPhone("+251911234567"));
        assertEquals("0711234567", ChapaGateway.localPhone("+251711234567"));
        assertNull(ChapaGateway.localPhone("+447700900123"));
        assertNull(ChapaGateway.localPhone(null));
    }

    private static String hmac(String key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data));
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
