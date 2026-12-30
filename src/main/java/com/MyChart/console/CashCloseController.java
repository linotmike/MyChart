package com.MyChart.console;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** The front desk closes the day's cash. */
@RestController
@RequestMapping("/api/v1/front-desk/{organizationId}/cash-close")
public class CashCloseController {
    private final CashCloseService service;

    public CashCloseController(CashCloseService service) {
        this.service = service;
    }

    @GetMapping
    public CashCloseService.Today today(@PathVariable UUID organizationId) {
        return service.today(organizationId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CashCloseService.Closed close(@PathVariable UUID organizationId, @RequestBody CashCloseService.CloseRequest request) {
        return service.close(organizationId, request);
    }
}
