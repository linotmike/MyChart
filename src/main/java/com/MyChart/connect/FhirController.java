package com.MyChart.connect;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** FHIR R4 endpoint for connected EMRs. See docs/CONNECTING.md. */
@RestController
@RequestMapping("/fhir/r4")
@Profile({"local", "staging", "prod"})
public class FhirController {
    static final MediaType FHIR_JSON = MediaType.parseMediaType("application/fhir+json");
    private final FhirImportService imports;
    private final FacilityRequestService requests;
    private final ActivationService activation;
    private final ObjectMapper mapper;

    public FhirController(FhirImportService imports, FacilityRequestService requests, ActivationService activation, ObjectMapper mapper) {
        this.imports = imports;
        this.requests = requests;
        this.activation = activation;
        this.mapper = mapper;
    }

    /** Patients' requests waiting for this facility (open ones unless {@code status} says otherwise). */
    @GetMapping("/Task")
    public ResponseEntity<ObjectNode> tasks(@RequestParam(required = false) String status, @AuthenticationPrincipal IntegrationPrincipal client) {
        return ResponseEntity.ok().contentType(FHIR_JSON).body(requests.search(client.facilityId(), status));
    }

    @GetMapping("/Task/{id}")
    public ResponseEntity<ObjectNode> task(@PathVariable String id, @AuthenticationPrincipal IntegrationPrincipal client) {
        return ResponseEntity.ok().contentType(FHIR_JSON).body(requests.read(client.facilityId(), taskId(id)));
    }

    /** The EMR's answer to a request: a new status and a note for the patient. */
    @PutMapping(value = "/Task/{id}", consumes = {"application/fhir+json", MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<ObjectNode> answer(@PathVariable String id, @RequestBody JsonNode task,
                                             @AuthenticationPrincipal IntegrationPrincipal client) {
        return ResponseEntity.ok().contentType(FHIR_JSON).body(requests.update(client.facilityId(), taskId(id), task));
    }

    /** An activation code to print on the patient's visit summary. */
    @PostMapping("/Patient/{id}/$activation-code")
    public ResponseEntity<Object> activationCode(@PathVariable String id, @AuthenticationPrincipal IntegrationPrincipal client) {
        ActivationService.IssuedCode issued = activation.issueForFacility(client.facilityId(), id);
        return ResponseEntity.ok().contentType(FHIR_JSON).body(Map.of("resourceType", "Parameters", "parameter", List.of(
                Map.of("name", "code", "valueString", issued.code()),
                Map.of("name", "expires", "valueDateTime", issued.expiresAt().toString()))));
    }

    private static java.util.UUID taskId(String id) {
        try {
            return java.util.UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw new FhirImportException("not-found", "Task/" + id + " not found");
        }
    }

    @PostMapping(consumes = {"application/fhir+json", MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<ObjectNode> bundle(@RequestBody JsonNode bundle, @AuthenticationPrincipal IntegrationPrincipal client) {
        return ResponseEntity.ok().contentType(FHIR_JSON).body(imports.importBundle(client.facilityId(), bundle));
    }

    /** What this server accepts, in FHIR's own format. Open without a key, as FHIR clients expect. */
    @GetMapping("/metadata")
    public ResponseEntity<Object> metadata() {
        List<Map<String, Object>> resources = List.of("Patient", "Practitioner", "Condition", "AllergyIntolerance",
                "MedicationRequest", "Encounter", "Appointment", "DiagnosticReport", "Observation").stream()
                .map(type -> Map.<String, Object>of("type", type, "interaction", List.of(Map.of("code", "update"))))
                .toList();
        return ResponseEntity.ok().contentType(FHIR_JSON).body(Map.of(
                "resourceType", "CapabilityStatement", "status", "active", "kind", "instance",
                "fhirVersion", "4.0.1", "format", List.of("application/fhir+json"),
                "software", Map.of("name", "MyChart Ethiopia"),
                "rest", List.of(Map.of("mode", "server",
                        "security", Map.of("description", "Authorization: Bearer <integration key issued to the facility>"),
                        "interaction", List.of(Map.of("code", "transaction"), Map.of("code", "batch")),
                        "resource", java.util.stream.Stream.concat(resources.stream(), java.util.stream.Stream.of(Map.<String, Object>of(
                                "type", "Task", "interaction", List.of(Map.of("code", "read"), Map.of("code", "search-type"), Map.of("code", "update")))))
                                .toList(),
                        "operation", List.of(Map.of("name", "activation-code", "definition", "Patient/$activation-code"))))));
    }

    @ExceptionHandler(FhirImportException.class)
    public ResponseEntity<Object> refused(FhirImportException failure) {
        HttpStatus status = "conflict".equals(failure.code()) ? HttpStatus.CONFLICT
                : "not-found".equals(failure.code()) ? HttpStatus.NOT_FOUND
                : "too-costly".equals(failure.code()) ? HttpStatus.PAYLOAD_TOO_LARGE : HttpStatus.BAD_REQUEST;
        return outcome(status, failure.code(), failure.getMessage());
    }

    @ExceptionHandler(com.MyChart.exceptions.ConflictException.class)
    public ResponseEntity<Object> conflict(com.MyChart.exceptions.ConflictException failure) {
        return outcome(HttpStatus.CONFLICT, "conflict", failure.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Object> unreadable() {
        return outcome(HttpStatus.BAD_REQUEST, "structure", "The body is not valid JSON");
    }

    private ResponseEntity<Object> outcome(HttpStatus status, String code, String text) {
        return ResponseEntity.status(status).contentType(FHIR_JSON).body(Map.of("resourceType", "OperationOutcome",
                "issue", List.of(Map.of("severity", "error", "code", code, "diagnostics", text))));
    }
}
