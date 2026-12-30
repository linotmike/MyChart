package com.MyChart.console;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/console")
public class ConsoleController {
    private final ConsoleService service;
    private final ConsoleMoneyService money;

    public ConsoleController(ConsoleService service, ConsoleMoneyService money) {
        this.service = service;
        this.money = money;
    }

    @GetMapping("/overview")
    public ConsoleService.Overview overview(@PathVariable UUID organizationId) {
        return service.overview(organizationId);
    }

    @GetMapping("/employees")
    public List<ConsoleService.Employee> employees(@PathVariable UUID organizationId) {
        return service.employees(organizationId);
    }

    @GetMapping("/employees/{memberId}/activity")
    public List<ConsoleService.ActivityItem> activity(@PathVariable UUID organizationId, @PathVariable UUID memberId) {
        return service.activity(organizationId, memberId);
    }

    @GetMapping("/patients")
    public List<ConsoleService.PatientRow> patients(@PathVariable UUID organizationId, @RequestParam(defaultValue = "") String q) {
        return service.patients(organizationId, q);
    }

    @GetMapping("/payments")
    public ConsoleMoneyService.Payments payments(@PathVariable UUID organizationId,
                                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                 @RequestParam(required = false) String method, @RequestParam(required = false) UUID staff) {
        return money.payments(organizationId, from, to, method, staff);
    }

    @GetMapping("/payments.csv")
    public ResponseEntity<byte[]> paymentsCsv(@PathVariable UUID organizationId,
                                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                              @RequestParam(required = false) String method, @RequestParam(required = false) UUID staff) {
        return csv(money.paymentsCsv(organizationId, from, to, method, staff), "mychart-payments-" + from + "-to-" + to + ".csv");
    }

    @GetMapping("/report")
    public ConsoleMoneyService.Report report(@PathVariable UUID organizationId,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return money.report(organizationId, from, to);
    }

    @GetMapping("/report.csv")
    public ResponseEntity<byte[]> reportCsv(@PathVariable UUID organizationId,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return csv(money.reportCsv(organizationId, from, to), "mychart-report-" + from + "-to-" + to + ".csv");
    }

    private static ResponseEntity<byte[]> csv(String body, String filename) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body.getBytes(StandardCharsets.UTF_8));
    }
}
