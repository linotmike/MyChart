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
@Profile({"local", "prod"})
public class FhirController {
    static final MediaType FHIR_JSON = MediaType.parseMediaType("application/fhir+json");
    private final FhirImportService imports;
    private final ObjectMapper mapper;

    public FhirController(FhirImportService imports, ObjectMapper mapper) {
        this.imports = imports;
        this.mapper = mapper;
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
                        "resource", resources))));
    }

    @ExceptionHandler(FhirImportException.class)
    public ResponseEntity<Object> refused(FhirImportException failure) {
        HttpStatus status = "conflict".equals(failure.code()) ? HttpStatus.CONFLICT
                : "too-costly".equals(failure.code()) ? HttpStatus.PAYLOAD_TOO_LARGE : HttpStatus.BAD_REQUEST;
        return outcome(status, failure.code(), failure.getMessage());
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
