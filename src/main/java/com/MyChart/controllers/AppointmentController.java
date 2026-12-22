package com.MyChart.controllers;

import com.MyChart.dto.AppointmentResponse;
import com.MyChart.dto.BookAppointmentRequest;
import com.MyChart.dto.RescheduleAppointmentRequest;
import com.MyChart.services.AppointmentService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/patients/{patientId}/appointments")
@Profile({"local", "staging", "prod"})
public class AppointmentController {

    private final AppointmentService appointmentService;

    public AppointmentController(AppointmentService appointmentService) {
        this.appointmentService = appointmentService;
    }

    @GetMapping
    public List<AppointmentResponse> listAppointments(@PathVariable UUID patientId) {
        return appointmentService.listForPatient(patientId);
    }

    @PostMapping
    public ResponseEntity<AppointmentResponse> bookAppointment(
            @PathVariable UUID patientId,
            @Valid @RequestBody BookAppointmentRequest request
    ) {
        AppointmentResponse response = appointmentService.book(patientId, request);
        return ResponseEntity.created(URI.create(
                "/api/v1/patients/" + patientId + "/appointments/" + response.id()
        )).body(response);
    }

    @PostMapping("/{appointmentId}/cancel")
    public AppointmentResponse cancelAppointment(
            @PathVariable UUID patientId,
            @PathVariable UUID appointmentId
    ) {
        return appointmentService.cancelForPatient(patientId, appointmentId);
    }

    @PostMapping("/{appointmentId}/reschedule")
    public AppointmentResponse rescheduleAppointment(@PathVariable UUID patientId, @PathVariable UUID appointmentId,
            @Valid @RequestBody RescheduleAppointmentRequest request) {
        return appointmentService.reschedule(patientId, appointmentId, request.startsAt());
    }
}
