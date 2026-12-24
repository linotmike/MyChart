package com.MyChart.controllers;

import com.MyChart.services.TimelineService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
public class TimelineController {
    private final TimelineService service;

    public TimelineController(TimelineService service) {
        this.service = service;
    }

    /** Everything in one list, newest first, with upcoming visits and the facilities that send records. */
    @GetMapping("/api/v1/patients/{patientId}/timeline")
    public TimelineService.Timeline timeline(@PathVariable UUID patientId) {
        return service.timeline(patientId);
    }
}
