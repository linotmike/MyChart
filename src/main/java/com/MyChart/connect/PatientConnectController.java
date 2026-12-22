package com.MyChart.connect;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The patient's side of connected facilities, and activation codes. */
@RestController
@Profile({"local", "staging", "prod"})
public class PatientConnectController {
    public record AppointmentRequestBody(@NotNull UUID facilityId, @Size(max = 1000) String details) {}

    public record CancellationBody(@Size(max = 1000) String details) {}

    public record ActivationBody(@Size(max = 30) String code, LocalDate dateOfBirth, @Size(max = 254) String email,
                                 @Size(max = 200) String password) {}

    private final FacilityRequestService requests;
    private final ActivationService activation;

    public PatientConnectController(FacilityRequestService requests, ActivationService activation) {
        this.requests = requests;
        this.activation = activation;
    }

    @GetMapping("/api/v1/patients/{patientId}/connected-facilities")
    public List<FacilityRequestService.ConnectedFacility> connectedFacilities(@PathVariable UUID patientId) {
        return requests.connectedFacilities(patientId);
    }

    @GetMapping("/api/v1/patients/{patientId}/facility-requests")
    public List<FacilityRequestService.RequestResponse> list(@PathVariable UUID patientId) {
        return requests.list(patientId);
    }

    @PostMapping("/api/v1/patients/{patientId}/facility-requests/appointment")
    @ResponseStatus(HttpStatus.CREATED)
    public FacilityRequestService.RequestResponse requestAppointment(@PathVariable UUID patientId,
                                                                     @Valid @RequestBody AppointmentRequestBody body) {
        return requests.requestAppointment(patientId, body.facilityId(), body.details());
    }

    @PostMapping("/api/v1/patients/{patientId}/appointments/{appointmentId}/cancellation-request")
    @ResponseStatus(HttpStatus.CREATED)
    public FacilityRequestService.RequestResponse requestCancellation(@PathVariable UUID patientId, @PathVariable UUID appointmentId,
                                                                      @Valid @RequestBody CancellationBody body) {
        return requests.requestCancellation(patientId, appointmentId, body.details());
    }

    @PostMapping("/api/v1/patients/{patientId}/activation-code")
    @ResponseStatus(HttpStatus.CREATED)
    public ActivationService.IssuedCode activationCode(@PathVariable UUID patientId) {
        return activation.issueFromChart(patientId);
    }

    /** Signed out: a patient joins with the code from their visit summary. */
    @PostMapping("/api/v1/activation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void activate(@Valid @RequestBody ActivationBody body, HttpServletRequest request) {
        activation.activate(new ActivationService.ActivationRequest(body.code(), body.dateOfBirth(), body.email(), body.password()),
                request.getRemoteAddr());
    }

    @ExceptionHandler(ActivationService.TooManyAttemptsException.class)
    public ResponseEntity<ProblemDetail> tooMany(ActivationService.TooManyAttemptsException failure) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "900")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, failure.getMessage()));
    }
}
