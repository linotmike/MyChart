package com.MyChart.controllers;

import com.MyChart.dto.PageResponse;
import com.MyChart.models.AccessAction;
import com.MyChart.models.AccessOutcome;
import com.MyChart.services.AccessLogService;
import com.MyChart.services.AccessLogService.AuditFilter;
import com.MyChart.services.AccessLogService.AuditRow;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/** The whole access log, for investigations by platform administrators. Searching and exporting are logged. */
@RestController
@Profile({"local", "staging", "prod"})
@RequestMapping("/api/v1/admin/audit")
public class AdminAuditController {
    private final AccessLogService log;

    public AdminAuditController(AccessLogService log) {
        this.log = log;
    }

    @GetMapping
    public PageResponse<AuditRow> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) UUID patient,
            @RequestParam(required = false) AccessAction action,
            @RequestParam(required = false) AccessOutcome outcome,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return log.search(new AuditFilter(from, to, actor, patient, action, outcome), Math.max(page, 0), size);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) UUID patient,
            @RequestParam(required = false) AccessAction action,
            @RequestParam(required = false) AccessOutcome outcome) {
        String csv = log.exportCsv(new AuditFilter(from, to, actor, patient, action, outcome));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"mychart-access-log.csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }
}
