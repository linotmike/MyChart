package com.MyChart.controllers;

import com.MyChart.dto.BillingDtos.PaymentState;
import com.MyChart.dto.BillingDtos.SandboxOutcome;
import com.MyChart.services.BillingService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/payments")
public class PaymentController {
    private static final String TX_REF = "MC-[A-Z0-9]{20}";
    private final BillingService service;
    private final ObjectMapper mapper;

    public PaymentController(BillingService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    /** The patient's page calls this after returning from checkout. The gateway's answer decides. */
    @PostMapping("/{txRef:" + TX_REF + "}/check")
    public PaymentState check(@PathVariable String txRef) {
        return service.check(txRef);
    }

    @PostMapping("/sandbox/{txRef:" + TX_REF + "}")
    public PaymentState sandbox(@PathVariable String txRef, @RequestBody SandboxOutcome outcome) {
        return service.completeSandbox(txRef, outcome.success());
    }

    /** Payment provider webhook. Unauthenticated, so it only prompts a verification call to the provider. */
    @PostMapping("/webhook")
    public ResponseEntity<Void> webhook(@RequestBody byte[] body,
                                        @RequestHeader(value = "chapa-signature", required = false) String signature,
                                        @RequestHeader(value = "x-chapa-signature", required = false) String altSignature) {
        if (body.length > 64 * 1024 || !service.webhookAuthentic(body, signature, altSignature)) {
            return ResponseEntity.status(401).build();
        }
        String txRef;
        try {
            JsonNode event = mapper.readTree(body);
            txRef = com.MyChart.utils.JsonText.of(event.path("tx_ref"), com.MyChart.utils.JsonText.of(event.path("trx_ref"), ""));
        } catch (tools.jackson.core.JacksonException malformed) {
            return ResponseEntity.badRequest().build();
        }
        if (txRef.matches(TX_REF)) service.webhook(txRef);
        return ResponseEntity.ok().build();
    }
}
