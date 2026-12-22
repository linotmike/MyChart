package com.MyChart.controllers;

import com.MyChart.dto.ClinicalRecordDtos.RefillRequestResponse;
import com.MyChart.services.ClinicalRecordService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The signed-in provider's work queue. */
@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/inbox")
public class InboxController {
    private final ClinicalRecordService records;

    public InboxController(ClinicalRecordService records) {
        this.records = records;
    }

    @GetMapping("/refill-requests")
    public List<RefillRequestResponse> refillRequests() {
        return records.refillInbox();
    }
}
