package com.MyChart.pharmacy;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
public class PharmacyController {
    private final PharmacyService service;

    public PharmacyController(PharmacyService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/pharmacies")
    public List<PharmacyService.Pharmacy> directory(@RequestParam(defaultValue = "") String q) {
        return service.directory(q);
    }

    @GetMapping("/api/v1/patients/{patientId}/pharmacy-orders")
    public PharmacyService.PatientOrders forPatient(@PathVariable UUID patientId) {
        return service.forPatient(patientId);
    }

    @PutMapping("/api/v1/patients/{patientId}/preferred-pharmacy")
    public PharmacyService.Pharmacy preferred(@PathVariable UUID patientId, @RequestBody PharmacyService.PreferredRequest request) {
        return service.setPreferred(patientId, request.pharmacyId());
    }

    @PostMapping("/api/v1/patients/{patientId}/medications/{medicationId}/pharmacy-orders")
    @ResponseStatus(HttpStatus.CREATED)
    public PharmacyService.Order send(@PathVariable UUID patientId, @PathVariable UUID medicationId,
                                      @RequestBody(required = false) PharmacyService.SendRequest request) {
        return service.send(patientId, medicationId, request == null ? null : request.pharmacyId());
    }

    @PostMapping("/api/v1/patients/{patientId}/pharmacy-orders/{orderId}/cancel")
    public PharmacyService.Order cancel(@PathVariable UUID patientId, @PathVariable UUID orderId) {
        return service.cancel(patientId, orderId);
    }

    @GetMapping("/api/v1/pharmacy")
    public List<PharmacyService.Pharmacy> workplaces() {
        return service.workplaces();
    }

    @GetMapping("/api/v1/pharmacy/{pharmacyId}/orders")
    public List<PharmacyService.Order> queue(@PathVariable UUID pharmacyId, @RequestParam(defaultValue = "false") boolean closed) {
        return service.queue(pharmacyId, closed);
    }

    @PostMapping("/api/v1/pharmacy/{pharmacyId}/orders/{orderId}/accept")
    public PharmacyService.Order accept(@PathVariable UUID pharmacyId, @PathVariable UUID orderId,
                                        @Valid @RequestBody PharmacyService.AcceptRequest request) {
        return service.accept(pharmacyId, orderId, request);
    }

    @PostMapping("/api/v1/pharmacy/{pharmacyId}/orders/{orderId}/decline")
    public PharmacyService.Order decline(@PathVariable UUID pharmacyId, @PathVariable UUID orderId,
                                         @Valid @RequestBody PharmacyService.DeclineRequest request) {
        return service.decline(pharmacyId, orderId, request);
    }

    @PostMapping("/api/v1/pharmacy/{pharmacyId}/orders/{orderId}/ready")
    public PharmacyService.Order ready(@PathVariable UUID pharmacyId, @PathVariable UUID orderId) {
        return service.ready(pharmacyId, orderId);
    }

    @PostMapping("/api/v1/pharmacy/{pharmacyId}/orders/{orderId}/dispense")
    public PharmacyService.Order dispense(@PathVariable UUID pharmacyId, @PathVariable UUID orderId,
                                          @Valid @RequestBody PharmacyService.DispenseRequest request) {
        return service.dispense(pharmacyId, orderId, request);
    }
}
