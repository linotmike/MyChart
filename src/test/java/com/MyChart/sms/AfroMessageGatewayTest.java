package com.MyChart.sms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Runs the AfroMessage client against a local stand-in. */
class AfroMessageGatewayTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<JsonNode> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuth = new AtomicReference<>();
    private final AtomicReference<String> reply = new AtomicReference<>();
    private HttpServer server;
    private AfroMessageGateway gateway;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/send", exchange -> {
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastBody.set(mapper.readTree(exchange.getRequestBody()));
            byte[] bytes = reply.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        gateway = new AfroMessageGateway("http://127.0.0.1:" + server.getAddress().getPort(), "synthetic-token", "e80ad9d8", "MyChart");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void sendsWithTheTokenIdentifierAndSender() {
        reply.set("{\"acknowledge\":\"success\",\"response\":{\"code\":\"202\",\"message_id\":\"abc-123\"}}");
        assertEquals("abc-123", gateway.send("+251911234567", "MyChart Ethiopia: test"));
        assertEquals("Bearer synthetic-token", lastAuth.get());
        assertEquals("e80ad9d8", lastBody.get().path("from").asText());
        assertEquals("MyChart", lastBody.get().path("sender").asText());
        assertEquals("+251911234567", lastBody.get().path("to").asText());
    }

    @Test
    void aRefusalIsAnError() {
        reply.set("{\"acknowledge\":\"error\",\"response\":{\"errors\":[\"Insufficient balance\"]}}");
        assertThrows(SmsGateway.SmsException.class, () -> gateway.send("+251911234567", "x"));
        AfroMessageGateway unreachable = new AfroMessageGateway("http://127.0.0.1:1", "t", "", "");
        assertThrows(SmsGateway.SmsException.class, () -> unreachable.send("+251911234567", "x"));
    }
}
