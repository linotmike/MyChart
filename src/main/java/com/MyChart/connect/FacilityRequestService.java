package com.MyChart.connect;

import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.*;
import com.MyChart.repositories.AppointmentRepository;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.services.ClinicalAccess;
import com.MyChart.services.Notifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Requests a patient makes of a facility that keeps its own EMR: refills of the medicines it prescribed, a new
 * visit, or cancelling a visit it booked. The EMR collects them as FHIR Tasks and answers by updating the Task;
 * MyChart passes the answer to the patient.
 */
@Service
public class FacilityRequestService {
    static final String KIND_SYSTEM = "https://mychart.et/fhir/CodeSystem/request-kind";
    private static final Set<FacilityRequest.Status> OPEN = EnumSet.of(FacilityRequest.Status.REQUESTED,
            FacilityRequest.Status.ACCEPTED, FacilityRequest.Status.IN_PROGRESS);

    public record ConnectedFacility(UUID id, String name, String phone, FacilityCapabilities capabilities) {}

    public record RequestResponse(UUID id, String facility, FacilityRequest.Kind kind, FacilityRequest.Status status,
                                  String about, String details, String responseNote, Instant createdAt, Instant updatedAt,
                                  UUID appointmentId, UUID medicationId) {}

    private final FacilityRequestRepository requests;
    private final PatientIdentifierRepository identifiers;
    private final PatientRepository patients;
    private final FacilityRepository facilities;
    private final AppointmentRepository appointments;
    private final ClinicalAccess access;
    private final Notifier notifier;
    private final ObjectMapper mapper;

    public FacilityRequestService(FacilityRequestRepository requests, PatientIdentifierRepository identifiers,
                                  PatientRepository patients, FacilityRepository facilities, AppointmentRepository appointments,
                                  ClinicalAccess access, Notifier notifier, ObjectMapper mapper) {
        this.requests = requests;
        this.identifiers = identifiers;
        this.patients = patients;
        this.facilities = facilities;
        this.appointments = appointments;
        this.access = access;
        this.notifier = notifier;
        this.mapper = mapper;
    }

    /* ------------------------------------------------------------ Patient side */

    /** Connected facilities that know this patient, where they can ask for a visit. */
    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    public List<ConnectedFacility> connectedFacilities(UUID patientId) {
        Map<UUID, ConnectedFacility> found = new LinkedHashMap<>();
        for (PatientIdentifier identifier : identifiers.findByPatient_Id(patientId)) {
            Facility facility = identifier.getFacility();
            if (facility.isOperational() && facility.getCapabilities().scheduling() == WorkflowAuthority.EXTERNAL) {
                found.putIfAbsent(facility.getId(), new ConnectedFacility(facility.getId(), facility.getName(), facility.getPhone(), facility.getCapabilities()));
            }
        }
        return List.copyOf(found.values());
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    public List<RequestResponse> list(UUID patientId) {
        return requests.findByPatient_IdOrderByCreatedAtDesc(patientId).stream().map(this::response).toList();
    }

    @Transactional
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    public RequestResponse requestAppointment(UUID patientId, UUID facilityId, String details) {
        Facility facility = facilities.findById(facilityId).filter(Facility::isOperational)
                .filter(found -> found.getCapabilities().scheduling() == WorkflowAuthority.EXTERNAL)
                .filter(found -> identifiers.existsByPatient_IdAndFacility_Id(patientId, found.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Facility not found"));
        String text = required(details, "Say what the visit is for and when suits you");
        Patient patient = patients.findById(patientId).orElseThrow();
        FacilityRequest request = requests.save(new FacilityRequest(facility, patient, FacilityRequest.Kind.APPOINTMENT, text,
                access.currentAccount().getId()));
        return response(request);
    }

    @Transactional
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    public RequestResponse requestCancellation(UUID patientId, UUID appointmentId, String details) {
        Appointment appointment = appointments.findById(appointmentId)
                .filter(found -> found.getPatient().getId().equals(patientId))
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found"));
        if (!appointment.isImported()) throw new BadRequestException("Cancel this visit directly");
        if (!appointment.getSourceFacility().isOperational()
                || appointment.getSourceFacility().getCapabilities().scheduling() != WorkflowAuthority.EXTERNAL) {
            throw new BadRequestException("External appointment requests are disabled at this institution");
        }
        if (appointment.getStatus() != AppointmentStatus.SCHEDULED || !appointment.getStartsAt().isAfter(Instant.now())) {
            throw new BadRequestException("Only future scheduled visits can be cancelled");
        }
        if (requests.existsByAppointment_IdAndKindAndStatusIn(appointmentId, FacilityRequest.Kind.APPOINTMENT_CANCEL, OPEN)) {
            throw new ConflictException("You already asked to cancel this visit");
        }
        FacilityRequest request = new FacilityRequest(appointment.getSourceFacility(), appointment.getPatient(),
                FacilityRequest.Kind.APPOINTMENT_CANCEL, optional(details), access.currentAccount().getId());
        request.forAppointment(appointment);
        return response(requests.save(request));
    }

    /** A refill of a medicine a connected facility prescribed goes to that facility. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refill(Medication medication, RefillRequest refill, UUID accountId) {
        if (!medication.getSourceFacility().isOperational()
                || medication.getSourceFacility().getCapabilities().refills() != WorkflowAuthority.EXTERNAL) {
            throw new BadRequestException("External refill requests are disabled at this institution");
        }
        FacilityRequest request = new FacilityRequest(medication.getSourceFacility(), medication.getPatient(),
                FacilityRequest.Kind.REFILL, null, accountId);
        request.forRefill(medication, refill);
        requests.save(request);
    }

    /* --------------------------------------------------------------- EMR side */

    @Transactional(readOnly = true)
    public ObjectNode search(UUID facilityId, String statusParam) {
        Set<FacilityRequest.Status> statuses = EnumSet.noneOf(FacilityRequest.Status.class);
        if (statusParam == null || statusParam.isBlank()) {
            statuses.addAll(OPEN);
        } else {
            for (String code : statusParam.split(",")) {
                FacilityRequest.Status status = FacilityRequest.Status.fromFhir(code.trim());
                if (status == null) throw new FhirImportException("Unknown Task status: " + code.trim());
                statuses.add(status);
            }
        }
        ObjectNode bundle = mapper.createObjectNode().put("resourceType", "Bundle").put("type", "searchset");
        var entries = bundle.putArray("entry");
        List<FacilityRequest> found = requests.findTop100ByFacility_IdAndStatusInOrderByCreatedAtAsc(facilityId, statuses);
        for (FacilityRequest request : found) {
            ObjectNode entry = entries.addObject();
            entry.put("fullUrl", "Task/" + request.getId());
            entry.set("resource", task(request));
        }
        bundle.put("total", found.size());
        return bundle;
    }

    @Transactional(readOnly = true)
    public ObjectNode read(UUID facilityId, UUID id) {
        return task(requests.findByIdAndFacility_Id(id, facilityId)
                .orElseThrow(() -> new FhirImportException("not-found", "Task/" + id + " not found")));
    }

    /** The EMR answers: accepted, in-progress, completed, rejected or cancelled, with a note for the patient. */
    @Transactional
    public ObjectNode update(UUID facilityId, UUID id, JsonNode body) {
        if (body == null || !"Task".equals(FhirImportService.text(body, "resourceType"))) {
            throw new FhirImportException("structure", "Send a Task");
        }
        FacilityRequest request = requests.findForUpdate(id, facilityId)
                .orElseThrow(() -> new FhirImportException("not-found", "Task/" + id + " not found"));
        FacilityRequest.Status next = FacilityRequest.Status.fromFhir(FhirImportService.text(body, "status"));
        if (next == null || next == FacilityRequest.Status.REQUESTED) {
            throw new FhirImportException("Task.status must be accepted, in-progress, completed, rejected or cancelled");
        }
        if (!request.getStatus().open()) {
            throw new FhirImportException("conflict", "This Task is already " + request.getStatus().fhir());
        }
        String note = Optional.ofNullable(FhirImportService.text(body.path("statusReason"), "text"))
                .orElse(FhirImportService.text(body.path("note").path(0), "text"));
        if (note != null && note.length() > 1000) note = note.substring(0, 1000);
        FacilityRequest.Status before = request.getStatus();
        request.answer(next, note);

        RefillRequest refill = request.getRefillRequest();
        // Accepting or completing a refill approves it; rejecting or cancelling denies it. In progress changes nothing yet.
        boolean decides = next != FacilityRequest.Status.IN_PROGRESS;
        if (refill != null && refill.getStatus() == RefillStatus.PENDING && decides) {
            boolean approved = next == FacilityRequest.Status.COMPLETED || next == FacilityRequest.Status.ACCEPTED;
            Medication medication = request.getMedication();
            if (approved && medication.getRefillsLeft() > 0) medication.setRefillsLeft(medication.getRefillsLeft() - 1);
            String decisionNote = note != null ? note : approved ? null : "Please contact " + request.getFacility().getName() + ".";
            if (decisionNote != null && decisionNote.length() > 500) decisionNote = decisionNote.substring(0, 499) + "…";
            refill.decide(approved ? RefillStatus.APPROVED : RefillStatus.DENIED, medication.getPrescribedBy(), decisionNote, Instant.now());
        }
        if (before != next) {
            String page = request.getKind() == FacilityRequest.Kind.REFILL ? "medications" : "visits";
            notifier.patient(request.getPatient(), "Update from " + request.getFacility().getName(),
                    request.getFacility().getName() + " answered your request.", page);
        }
        return task(request);
    }

    /* ---------------------------------------------------------------- Helpers */

    private ObjectNode task(FacilityRequest request) {
        ObjectNode task = mapper.createObjectNode();
        task.put("resourceType", "Task");
        task.put("id", request.getId().toString());
        task.put("status", request.getStatus().fhir());
        task.put("intent", "order");
        ObjectNode code = task.putObject("code");
        String kind = switch (request.getKind()) {
            case REFILL -> "refill";
            case APPOINTMENT -> "appointment";
            case APPOINTMENT_CANCEL -> "appointment-cancel";
        };
        code.putArray("coding").addObject().put("system", KIND_SYSTEM).put("code", kind);
        code.put("text", about(request.getKind()));
        String patientId = identifiers.findByPatient_Id(request.getPatient().getId()).stream()
                .filter(identifier -> identifier.getFacility().getId().equals(request.getFacility().getId())
                        && PatientIdentifier.RESOURCE_ID.equals(identifier.getSystem()))
                .map(PatientIdentifier::getValue).findFirst().orElse(null);
        ObjectNode forPatient = task.putObject("for");
        if (patientId != null) forPatient.put("reference", "Patient/" + patientId);
        forPatient.put("display", request.getPatient().getGivenName() + " " + request.getPatient().getFamilyName());
        if (request.getMedication() != null && request.getMedication().getExternalId() != null) {
            task.putObject("focus").put("reference", "MedicationRequest/" + request.getMedication().getExternalId())
                    .put("display", request.getMedication().getName());
        }
        if (request.getAppointment() != null && request.getAppointment().getExternalId() != null) {
            task.putObject("focus").put("reference", "Appointment/" + request.getAppointment().getExternalId());
        }
        if (request.getDetails() != null) task.put("description", request.getDetails());
        task.put("authoredOn", request.getCreatedAt().toString());
        task.put("lastModified", request.getUpdatedAt().toString());
        task.putObject("requester").put("display", "Patient, through MyChart Ethiopia");
        if (request.getResponseNote() != null) task.putArray("note").addObject().put("text", request.getResponseNote());
        return task;
    }

    private RequestResponse response(FacilityRequest request) {
        String about = switch (request.getKind()) {
            case REFILL -> request.getMedication() == null ? "Refill" : "Refill: " + request.getMedication().getName();
            case APPOINTMENT -> "New visit";
            case APPOINTMENT_CANCEL -> "Cancel the visit on " + (request.getAppointment() == null ? "" :
                    java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
                            .format(request.getAppointment().getStartsAt().atZone(java.time.ZoneId.of("Africa/Addis_Ababa"))));
        };
        return new RequestResponse(request.getId(), request.getFacility().getName(), request.getKind(), request.getStatus(),
                about, request.getDetails(), request.getResponseNote(), request.getCreatedAt(), request.getUpdatedAt(),
                request.getAppointment() == null ? null : request.getAppointment().getId(),
                request.getMedication() == null ? null : request.getMedication().getId());
    }

    private static String about(FacilityRequest.Kind kind) {
        return switch (kind) {
            case REFILL -> "Refill request";
            case APPOINTMENT -> "Appointment request";
            case APPOINTMENT_CANCEL -> "Cancellation request";
        };
    }

    private static String required(String value, String message) {
        String text = optional(value);
        if (text == null) throw new BadRequestException(message);
        return text;
    }

    private static String optional(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.trim();
        if (text.length() > 1000) throw new BadRequestException("Keep it under 1,000 characters");
        return text;
    }
}
