package com.MyChart.console;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/console")
public class ConsoleController {
    private final ConsoleService service;

    public ConsoleController(ConsoleService service) {
        this.service = service;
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
}
