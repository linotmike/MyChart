package com.MyChart.payments;

import tools.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Chapa (chapa.co) hosted checkout. Patients choose telebirr, CBE Birr, M-Pesa, cards or bank transfer on
 * Chapa's page.
 *
 * <p>Chapa's documentation is not consistent about what its webhook signature covers, so a webhook is only
 * a prompt to call the verify API. The verify response decides, and its amount, currency and reference must
 * match the payment we started.
 */
public class ChapaGateway implements PaymentGateway {
    private final RestClient client;
    private final String webhookSecret;

    public ChapaGateway(String baseUrl, String secretKey, String webhookSecret) {
        if (secretKey == null || secretKey.isBlank()) throw new IllegalStateException("CHAPA_SECRET_KEY is required for Chapa payments");
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + secretKey).build();
        this.webhookSecret = webhookSecret == null ? "" : webhookSecret;
    }

    @Override
    public String name() {
        return "CHAPA";
    }

    @Override
    public Checkout start(CheckoutRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", request.amount().toPlainString());
        body.put("currency", request.currency());
        body.put("tx_ref", request.txRef());
        body.put("return_url", request.returnUrl());
        if (request.email() != null) body.put("email", request.email());
        if (request.firstName() != null) body.put("first_name", request.firstName());
        if (request.lastName() != null) body.put("last_name", request.lastName());
        String phone = localPhone(request.phone());
        if (phone != null) body.put("phone_number", phone);
        body.put("customization", Map.of("title", "MyChart Ethiopia", "description", "Medical bill payment"));
        try {
            JsonNode response = client.post().uri("/transaction/initialize").contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(JsonNode.class);
            String url = response == null ? "" : com.MyChart.utils.JsonText.of(response.path("data").path("checkout_url"), "");
            if (!url.startsWith("https://")) throw new GatewayException("Chapa did not return a checkout link");
            return new Checkout(url, false);
        } catch (RestClientException failure) {
            throw new GatewayException("Chapa could not start the payment", failure);
        }
    }

    @Override
    public Verification verify(String txRef) {
        try {
            JsonNode response = client.get().uri("/transaction/verify/{txRef}", txRef).retrieve().body(JsonNode.class);
            JsonNode data = response == null ? null : response.path("data");
            if (data == null || data.isMissingNode() || data.isNull()) return Verification.pending(txRef);
            String status = com.MyChart.utils.JsonText.of(data.path("status"), "").toLowerCase();
            Outcome outcome = switch (status) {
                case "success" -> Outcome.SUCCESS;
                case "failed", "cancelled", "canceled", "reversed" -> Outcome.FAILED;
                default -> Outcome.PENDING;
            };
            BigDecimal amount = data.hasNonNull("amount") ? new BigDecimal(data.path("amount").asString()) : null;
            return new Verification(outcome, amount, com.MyChart.utils.JsonText.of(data.path("currency"), null), com.MyChart.utils.JsonText.of(data.path("tx_ref"), null),
                    com.MyChart.utils.JsonText.of(data.path("reference"), null));
        } catch (RestClientException | NumberFormatException failure) {
            throw new GatewayException("Chapa could not confirm the payment", failure);
        }
    }

    @Override
    public boolean webhookAuthentic(byte[] body, String signature, String altSignature) {
        if (webhookSecret.isBlank()) return false;
        String overBody = hmac(webhookSecret.getBytes(StandardCharsets.UTF_8), body);
        String overSecret = hmac(webhookSecret.getBytes(StandardCharsets.UTF_8), webhookSecret.getBytes(StandardCharsets.UTF_8));
        return matches(altSignature, overBody) || matches(signature, overBody) || matches(signature, overSecret);
    }

    /** Chapa wants 09xxxxxxxx or 07xxxxxxxx. Anything else is left out, since the field is optional. */
    static String localPhone(String e164) {
        if (e164 == null) return null;
        if (e164.matches("\\+251[79]\\d{8}")) return "0" + e164.substring(4);
        return null;
    }

    private static String hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data));
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static boolean matches(String given, String expected) {
        return given != null && MessageDigest.isEqual(given.trim().toLowerCase().getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }
}
