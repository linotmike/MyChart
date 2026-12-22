package com.MyChart.controllers;

import com.MyChart.dto.AcceptInvitationRequest;
import com.MyChart.dto.ProxyDtos.InviteProxyRequest;
import com.MyChart.dto.ProxyDtos.ProxyResponse;
import com.MyChart.services.ProxyService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Profile({"local", "staging", "prod"})
public class ProxyController {
    private final ProxyService service;

    public ProxyController(ProxyService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/patients/{patientId}/proxies")
    public List<ProxyResponse> list(@PathVariable UUID patientId) {
        return service.list(patientId);
    }

    @PostMapping("/api/v1/patients/{patientId}/proxies")
    @ResponseStatus(HttpStatus.CREATED)
    public ProxyResponse invite(@PathVariable UUID patientId, @Valid @RequestBody InviteProxyRequest request) {
        return service.invite(patientId, request);
    }

    @DeleteMapping("/api/v1/patients/{patientId}/proxies/{proxyId}")
    public ProxyResponse revoke(@PathVariable UUID patientId, @PathVariable UUID proxyId) {
        return service.revoke(patientId, proxyId);
    }

    @PostMapping("/api/v1/proxies/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void accept(@Valid @RequestBody AcceptInvitationRequest request) {
        service.accept(request);
    }
}
