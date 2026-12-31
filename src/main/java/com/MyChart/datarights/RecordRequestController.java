package com.MyChart.datarights;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
public class RecordRequestController {
    private final RecordRequestService service;

    public RecordRequestController(RecordRequestService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/patients/{patientId}/record-requests")
    public List<RecordRequestService.View> mine(@PathVariable UUID patientId) {
        return service.mine(patientId);
    }

    @PostMapping("/api/v1/patients/{patientId}/record-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public RecordRequestService.View ask(@PathVariable UUID patientId, @Valid @RequestBody RecordRequestService.AskRequest request) {
        return service.ask(patientId, request);
    }

    @PostMapping("/api/v1/patients/{patientId}/record-requests/{requestId}/withdraw")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@PathVariable UUID patientId, @PathVariable UUID requestId) {
        service.withdraw(patientId, requestId);
    }

    @PostMapping("/api/v1/patients/{patientId}/record-export")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void exported(@PathVariable UUID patientId) {
        service.exported(patientId);
    }

    @GetMapping("/api/v1/inbox/record-requests")
    public List<RecordRequestService.View> doctorInbox() {
        return service.doctorInbox();
    }

    @GetMapping("/api/v1/admin/record-requests")
    public List<RecordRequestService.View> administratorInbox() {
        return service.administratorInbox();
    }

    @PostMapping("/api/v1/record-requests/{requestId}/decision")
    public RecordRequestService.View decide(@PathVariable UUID requestId, @Valid @RequestBody RecordRequestService.DecideRequest request) {
        return service.decide(requestId, request);
    }
}
