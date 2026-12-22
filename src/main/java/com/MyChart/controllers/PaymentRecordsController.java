package com.MyChart.controllers;

import com.MyChart.dto.BillingDtos.PaymentRecord;
import com.MyChart.dto.BillingDtos.RefundRequest;
import com.MyChart.services.BillingService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** A patient's payments with their history, and refunds of payments flagged for review. Clinic billing staff only. */
@RestController
@RequestMapping("/api/v1/patients/{patientId}/payments")
@Profile({"local", "staging", "prod"})
public class PaymentRecordsController {
    private final BillingService billing;

    public PaymentRecordsController(BillingService billing) {
        this.billing = billing;
    }

    @GetMapping
    public List<PaymentRecord> payments(@PathVariable UUID patientId) {
        return billing.paymentsFor(patientId);
    }

    @PostMapping("/{txRef}/refund")
    public PaymentRecord refund(@PathVariable UUID patientId, @PathVariable String txRef, @Valid @RequestBody RefundRequest request) {
        return billing.recordRefund(patientId, txRef, request.reference(), request.note());
    }
}
