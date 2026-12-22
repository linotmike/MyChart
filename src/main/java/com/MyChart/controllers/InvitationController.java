package com.MyChart.controllers;

import com.MyChart.dto.AcceptInvitationRequest;
import com.MyChart.dto.InvitationResponse;
import com.MyChart.dto.InviteEmailRequest;
import com.MyChart.services.InvitationService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/invitations")
@Profile({"local", "staging", "prod"})
public class InvitationController {
    private final InvitationService service;

    public InvitationController(InvitationService service) {
        this.service = service;
    }

    @PostMapping("/patients/{patientId}")
    @ResponseStatus(HttpStatus.CREATED)
    public InvitationResponse patient(@PathVariable UUID patientId, @Valid @RequestBody InviteEmailRequest request) {
        return service.invitePatient(patientId, request.email());
    }

    @PostMapping("/staff")
    @ResponseStatus(HttpStatus.CREATED)
    public InvitationResponse staff(@Valid @RequestBody InviteEmailRequest request) {
        return service.inviteStaff(request.email());
    }

    @PostMapping("/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void accept(@Valid @RequestBody AcceptInvitationRequest request) {
        service.accept(request);
    }
}
