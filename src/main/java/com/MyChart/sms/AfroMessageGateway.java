package com.MyChart.sms;

import tools.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AfroMessage (afromessage.com), an Ethiopian SMS provider.
 *
 * <p>Uses {@code POST /api/send} with a bearer token, the account's identifier id ({@code from}) and an approved
 * sender name. Check these against your AfroMessage account before launch; the provider's public documentation
 * was not available when this was written.
 */
public class AfroMessageGateway implements SmsGateway {
    private final RestClient client;
    private final String identifierId;
    private final String sender;

    public AfroMessageGateway(String baseUrl, String token, String identifierId, String sender) {
        if (token == null || token.isBlank()) throw new IllegalStateException("AFROMESSAGE_TOKEN is required for AfroMessage");
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + token).build();
        this.identifierId = identifierId == null ? "" : identifierId;
        this.sender = sender == null ? "" : sender;
    }

    @Override
    public String send(String to, String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (!identifierId.isBlank()) body.put("from", identifierId);
        if (!sender.isBlank()) body.put("sender", sender);
        body.put("to", to);
        body.put("message", text);
        try {
            JsonNode response = client.post().uri("/api/send").contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(JsonNode.class);
            if (response == null || !"success".equalsIgnoreCase(com.MyChart.utils.JsonText.of(response.path("acknowledge"), ""))) {
                throw new SmsException("AfroMessage refused the message");
            }
            return com.MyChart.utils.JsonText.of(response.path("response").path("message_id"), "");
        } catch (RestClientException failure) {
            throw new SmsException("AfroMessage could not be reached", failure);
        }
    }
}
