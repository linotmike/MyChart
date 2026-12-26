package com.MyChart.controllers;

import com.MyChart.dto.BillingDtos.BillResponse;
import com.MyChart.dto.BillingDtos.CreateBillRequest;
import com.MyChart.dto.BillingDtos.PaymentStarted;
import com.MyChart.dto.BillingDtos.StartPaymentRequest;
import com.MyChart.dto.BillingDtos.VoidBillRequest;
import com.MyChart.services.BillingService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/patients/{patientId}/bills")
public class BillingController {
    private final BillingService service;

    public BillingController(BillingService service) {
        this.service = service;
    }

    @GetMapping
    public List<BillResponse> list(@PathVariable UUID patientId) {
        return service.list(patientId);
    }

    @GetMapping("/facilities")
    public List<com.MyChart.dto.FacilityResponse> facilities(@PathVariable UUID patientId) {
        return service.billingFacilities(patientId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BillResponse create(@PathVariable UUID patientId, @Valid @RequestBody CreateBillRequest request) {
        return service.create(patientId, request);
    }

    @PutMapping("/{billId}/void")
    public BillResponse voidBill(@PathVariable UUID patientId, @PathVariable UUID billId, @Valid @RequestBody VoidBillRequest request) {
        return service.voidBill(patientId, billId, request);
    }

    @PostMapping("/{billId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentStarted pay(@PathVariable UUID patientId, @PathVariable UUID billId,
                              @RequestBody(required = false) StartPaymentRequest request) {
        return service.startPayment(patientId, billId, request);
    }

    /** A cash or card payment taken at the clinic's counter. */
    @PostMapping("/{billId}/counter-payments")
    @ResponseStatus(HttpStatus.CREATED)
    public com.MyChart.services.BillingService.CounterPaymentResponse counter(@PathVariable UUID patientId, @PathVariable UUID billId,
            @Valid @RequestBody com.MyChart.services.BillingService.CounterPaymentRequest request) {
        return service.recordCounterPayment(patientId, billId, request);
    }
}
