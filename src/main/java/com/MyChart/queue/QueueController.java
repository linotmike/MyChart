package com.MyChart.queue;

import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
public class QueueController {
    private final QueueService service;

    public QueueController(QueueService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/front-desk/{organizationId}/queue")
    @ResponseStatus(HttpStatus.CREATED)
    public QueueService.Entry checkIn(@PathVariable UUID organizationId, @Valid @RequestBody QueueService.CheckInRequest request) {
        return service.checkIn(organizationId, request);
    }

    @GetMapping("/api/v1/front-desk/{organizationId}/queue")
    public List<QueueService.Entry> day(@PathVariable UUID organizationId, @RequestParam UUID facilityId,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.day(organizationId, facilityId, date);
    }

    @PostMapping("/api/v1/front-desk/{organizationId}/queue/{entryId}/left")
    public QueueService.Entry leftAtDesk(@PathVariable UUID organizationId, @PathVariable UUID entryId) {
        return service.leftByFrontDesk(organizationId, entryId);
    }

    @GetMapping("/api/v1/queue")
    public List<QueueService.Room> waitingRooms() {
        return service.waitingRooms();
    }

    @PostMapping("/api/v1/queue/facilities/{facilityId}/call-next")
    public QueueService.Entry callNext(@PathVariable UUID facilityId) {
        return service.callNext(facilityId);
    }

    @PostMapping("/api/v1/queue/{entryId}/call")
    public QueueService.Entry call(@PathVariable UUID entryId) {
        return service.call(entryId);
    }

    @PostMapping("/api/v1/queue/{entryId}/return")
    public QueueService.Entry backToQueue(@PathVariable UUID entryId) {
        return service.backToQueue(entryId);
    }

    @PostMapping("/api/v1/queue/{entryId}/done")
    public QueueService.Entry done(@PathVariable UUID entryId) {
        return service.done(entryId);
    }

    @PostMapping("/api/v1/queue/{entryId}/left")
    public QueueService.Entry left(@PathVariable UUID entryId) {
        return service.leftByDoctor(entryId);
    }
}
