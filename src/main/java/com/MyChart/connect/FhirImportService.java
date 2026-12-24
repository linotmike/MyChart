package com.MyChart.connect;

import com.MyChart.models.*;
import com.MyChart.repositories.*;
import com.MyChart.services.Notifier;
import com.MyChart.utils.PatientIdentifiers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Accepts FHIR R4 resources from a connected facility's EMR and keeps MyChart's copy in step with it.
 *
 * <p>Resources are matched by the id they have in the sending EMR, so sending the same resource again updates
 * it. Patients are matched by that id, then by the facility's own identifiers (such as its medical record
 * number), then by Fayda number. Clinicians the EMR names are matched to MyChart doctors affiliated with the
 * facility by email; otherwise MyChart shows their name as the EMR gives it.</p>
 *
 * <p>A {@code transaction} bundle is all or nothing. A {@code batch} bundle accepts what it can and reports each
 * entry. The full list of what is read from each resource is in docs/CONNECTING.md.</p>
 */
@Service
public class FhirImportService {
    public static final String FAYDA = "urn:et:fayda";
    static final String ICD10 = "http://hl7.org/fhir/sid/icd-10";
    private static final Logger logger = LoggerFactory.getLogger(FhirImportService.class);
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    private static final Pattern ICD10_CODE = Pattern.compile("^[A-Za-z][0-9][0-9A-Za-z](\\.[0-9A-Za-z]{1,4})?$");
    private static final int MAX_ENTRIES = 500;
    private static final List<String> ORDER = List.of("Patient", "Practitioner", "Condition", "AllergyIntolerance",
            "MedicationRequest", "Encounter", "Appointment", "DiagnosticReport", "Observation");

    private final FacilityRepository facilities;
    private final PatientRepository patients;
    private final PatientIdentifierRepository identifiers;
    private final ProviderRepository providers;
    private final ProviderFacilityAffiliationRepository affiliations;
    private final PatientProviderGrantRepository grants;
    private final ConditionRepository conditions;
    private final AllergyRepository allergies;
    private final MedicationRepository medications;
    private final LabResultRepository results;
    private final EncounterRepository encounters;
    private final AppointmentRepository appointments;
    private final Notifier notifier;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final com.MyChart.identity.IdentityMatchRepository matches;
    private final SynchronizationService synchronization;

    public FhirImportService(FacilityRepository facilities, PatientRepository patients, PatientIdentifierRepository identifiers,
                             ProviderRepository providers, ProviderFacilityAffiliationRepository affiliations,
                             PatientProviderGrantRepository grants, ConditionRepository conditions,
                             AllergyRepository allergies, MedicationRepository medications, LabResultRepository results,
                             EncounterRepository encounters, AppointmentRepository appointments, Notifier notifier,
                             ObjectMapper mapper, PlatformTransactionManager transactions,
                             com.MyChart.identity.IdentityMatchRepository matches, SynchronizationService synchronization) {
        this.synchronization = synchronization;
        this.matches = matches;
        this.facilities = facilities;
        this.patients = patients;
        this.identifiers = identifiers;
        this.providers = providers;
        this.affiliations = affiliations;
        this.grants = grants;
        this.conditions = conditions;
        this.allergies = allergies;
        this.medications = medications;
        this.results = results;
        this.encounters = encounters;
        this.appointments = appointments;
        this.notifier = notifier;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** One processed entry: its HTTP-style status, where it lives in MyChart, and any problem. */
    record Outcome(String status, String location, String problem, String code) {
        Outcome(String status, String location, String problem) {
            this(status, location, problem, problem == null ? null : "invalid");
        }
    }

    /** Accepts a Bundle of type transaction or batch and returns the matching response Bundle. */
    public ObjectNode importBundle(UUID facilityId, JsonNode bundle) {
        UUID attempt = synchronization.start(facilityId, text(bundle, "type"));
        try {
            return processBundle(facilityId, bundle, attempt).put("id", attempt.toString());
        } catch (RuntimeException failure) {
            try {
                synchronization.failed(attempt, failure instanceof FhirImportException fhir ? fhir.code() : "exception");
            } catch (RuntimeException journalFailure) {
                failure.addSuppressed(journalFailure);
                logger.error("Could not finalize failed import {}", attempt, journalFailure);
            }
            throw failure;
        }
    }

    private ObjectNode processBundle(UUID facilityId, JsonNode bundle, UUID attempt) {
        if (bundle == null || !"Bundle".equals(text(bundle, "resourceType"))) {
            throw new FhirImportException("structure", "Send a FHIR Bundle of type transaction or batch");
        }
        String type = text(bundle, "type");
        boolean atomic = "transaction".equals(type);
        if (!atomic && !"batch".equals(type)) throw new FhirImportException("structure", "Bundle.type must be transaction or batch");
        JsonNode entries = bundle.path("entry");
        if (!entries.isArray() || entries.isEmpty()) throw new FhirImportException("structure", "The bundle has no entries");
        if (entries.size() > MAX_ENTRIES) throw new FhirImportException("too-costly", "Send at most " + MAX_ENTRIES + " entries per bundle");

        Map<String, JsonNode> byFullUrl = new HashMap<>();
        Map<String, JsonNode> byTypeAndId = new HashMap<>();
        Set<String> observationsInReports = new HashSet<>();
        for (JsonNode entry : entries) {
            JsonNode resource = entry.path("resource");
            String key = text(resource, "resourceType") + "/" + text(resource, "id");
            if (byTypeAndId.putIfAbsent(key, resource) != null) {
                throw new FhirImportException("conflict", "A bundle must not repeat a resource type/id");
            }
            if (entry.hasNonNull("fullUrl") && byFullUrl.putIfAbsent(entry.get("fullUrl").asText(), resource) != null) {
                throw new FhirImportException("conflict", "A bundle must not repeat fullUrl");
            }
        }
        for (JsonNode entry : entries) {
            JsonNode resource = entry.path("resource");
            if ("DiagnosticReport".equals(text(resource, "resourceType"))) {
                for (JsonNode ref : resource.path("result")) observationsInReports.add(text(ref, "reference"));
            }
        }
        Context context = new Context(facilityId, byFullUrl, byTypeAndId);

        // Patients and clinicians first, so other resources can point at them, whatever order they were sent in.
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) order.add(i);
        order.sort(Comparator.comparingInt(i -> rank(text(entries.get(i).path("resource"), "resourceType"))));

        Outcome[] outcomes = new Outcome[entries.size()];
        if (atomic) {
            transaction.executeWithoutResult(status -> {
                for (int i : order) {
                    try {
                        outcomes[i] = apply(context, entries.get(i), observationsInReports);
                    } catch (FhirImportException failure) {
                        // A failed transaction is a bad request as a whole, whatever went wrong in the entry.
                        throw new FhirImportException("conflict".equals(failure.code()) ? "conflict" : "invalid",
                                "Entry " + i + ": " + failure.getMessage());
                    }
                }
                synchronization.finish(attempt, entries.size(), 0);
            });
        } else {
            for (int i : order) {
                try {
                    outcomes[i] = transaction.execute(status -> {
                        Outcome outcome = apply(context, entries.get(i), observationsInReports);
                        synchronization.processed(attempt, true);
                        return outcome;
                    });
                } catch (FhirImportException failure) {
                    synchronization.processed(attempt, false);
                    outcomes[i] = new Outcome("conflict".equals(failure.code()) ? "409 Conflict" : "400 Bad Request",
                            null, failure.getMessage(), failure.code());
                }
            }
            int rejected = (int) Arrays.stream(outcomes).filter(outcome -> outcome.problem() != null).count();
            synchronization.finish(attempt, entries.size() - rejected, rejected);
        }
        logger.info("Imported a {} of {} entries from facility {}", type, entries.size(), facilityId);
        return response(atomic ? "transaction-response" : "batch-response", outcomes);
    }

    private Outcome apply(Context context, JsonNode entry, Set<String> observationsInReports) {
        JsonNode resource = entry.path("resource");
        String type = text(resource, "resourceType");
        if (type == null) throw new FhirImportException("Each entry needs a resource with a resourceType");
        String id = sourceId(resource, type);
        Facility facility = context.facility();
        boolean allowed = switch (type) {
            case "Patient", "Practitioner" -> facility.isConnected();
            case "Appointment" -> facility.getCapabilities().scheduling() == WorkflowAuthority.EXTERNAL;
            case "DiagnosticReport", "Observation" -> facility.getCapabilities().resultsAuthority() == WorkflowAuthority.EXTERNAL;
            default -> facility.getCapabilities().clinical() == WorkflowAuthority.EXTERNAL;
        };
        if (!facility.isOperational() || !allowed) {
            throw new FhirImportException("not-supported", "This resource's external workflow is disabled at the facility");
        }
        List<JsonNode> dependencies = new ArrayList<>();
        if ("DiagnosticReport".equals(type)) {
            for (JsonNode reference : resource.path("result")) {
                JsonNode observation = context.resolve(text(reference, "reference"));
                if (observation != null) {
                    String observationId = sourceId(observation, "Observation");
                    var observationVersion = synchronization.incoming(observation, List.of());
                    synchronization.validate(synchronization.previous(facility.getId(), "Observation", observationId), observationVersion);
                    dependencies.add(observation);
                }
            }
        }
        var incoming = synchronization.incoming(resource, dependencies);
        var previous = synchronization.previous(facility.getId(), type, id);
        synchronization.validate(previous, incoming);
        if (previous != null && previous.contentHash().equals(incoming.hash()) && !"Patient".equals(type)) {
            return new Outcome("200 OK", previous.location(), null);
        }
        Outcome outcome = switch (type) {
            case "Patient" -> patient(context, facility, resource);
            case "Practitioner" -> {
                Provider provider = practitioner(facility, id, resource);
                yield new Outcome("200 OK", "Practitioner/" + provider.getId(), null);
            }
            case "Condition" -> condition(context, facility, resource);
            case "AllergyIntolerance" -> allergy(context, facility, resource);
            case "MedicationRequest" -> medication(context, facility, resource);
            case "Encounter" -> encounter(context, facility, resource);
            case "Appointment" -> appointment(context, facility, resource);
            case "DiagnosticReport" -> report(context, facility, resource);
            case "Observation" -> {
                if (!observationsInReports.contains("Observation/" + id) && !observationsInReports.contains(text(entry, "fullUrl"))) {
                    throw new FhirImportException("not-supported", "Send Observations as results of a DiagnosticReport");
                }
                yield new Outcome("200 OK", null, null);
            }
            default -> throw new FhirImportException("not-supported", type + " is not accepted. See docs/CONNECTING.md for the list.");
        };
        synchronization.store(facility.getId(), type, id, incoming, outcome.location());
        return outcome;
    }

    private static String sourceId(JsonNode resource, String type) {
        String id = text(resource, "id");
        if (id == null || id.isBlank() || id.length() > 160) {
            throw new FhirImportException("Each " + type + " needs its id from your system (resource.id, at most 160 characters)");
        }
        return id;
    }

    /* --------------------------------------------------------------- Patient */

    private Outcome patient(Context context, Facility facility, JsonNode resource) {
        String sourceId = text(resource, "id");
        String nationalId = null;
        List<String[]> local = new ArrayList<>();
        for (JsonNode identifier : resource.path("identifier")) {
            String system = text(identifier, "system");
            String value = text(identifier, "value");
            if (system == null || value == null || value.isBlank()) continue;
            if (FAYDA.equals(system)) {
                try {
                    nationalId = PatientIdentifiers.nationalId(value);
                } catch (RuntimeException invalid) {
                    throw new FhirImportException("Patient " + sourceId + ": the Fayda number must be 12 digits");
                }
            } else {
                if (system.length() > 200 || value.length() > 120) throw new FhirImportException("Patient " + sourceId + ": identifier too long");
                local.add(new String[] {system, value.trim()});
            }
        }

        Optional<Patient> match = identifiers.findByFacility_IdAndSystemAndValue(facility.getId(), PatientIdentifier.RESOURCE_ID, sourceId)
                .map(PatientIdentifier::getPatient);
        for (String[] identifier : local) {
            if (match.isPresent()) break;
            match = identifiers.findByFacility_IdAndSystemAndValue(facility.getId(), identifier[0], identifier[1]).map(PatientIdentifier::getPatient);
        }
        // A Fayda number, or the same name and birth date, is not proof that this is the same person. Such
        // records are kept apart and offered to an administrator to review (see IdentityReviewService).

        boolean created = match.isEmpty();
        Patient patient = match.orElseGet(Patient::new);
        if (created) {
            JsonNode name = first(resource.path("name"), "official");
            String given = name == null ? null : first(name.path("given"));
            String family = name == null ? null : text(name, "family");
            if (given == null || family == null) throw new FhirImportException("Patient " + sourceId + " needs name.given and name.family");
            LocalDate birthDate = date(text(resource, "birthDate"));
            if (birthDate == null) throw new FhirImportException("Patient " + sourceId + " needs birthDate");
            patient.setGivenName(limit(given, 100));
            patient.setFamilyName(limit(family, 100));
            patient.setDateOfBirth(birthDate);
        }
        // A shared patient's details are never overwritten by one facility; gaps are filled in.
        if (patient.getNationalId() == null && nationalId != null && !patients.existsByNationalId(nationalId)) {
            patient.setNationalId(nationalId);
        }
        if (patient.getPhoneNumber() == null) {
            for (JsonNode telecom : resource.path("telecom")) {
                if ("phone".equals(text(telecom, "system")) && text(telecom, "value") != null) {
                    try {
                        patient.setPhoneNumber(PatientIdentifiers.phoneNumber(text(telecom, "value")));
                        break;
                    } catch (RuntimeException ignored) {
                        // Not a number MyChart can text; leave it out rather than refuse the patient.
                    }
                }
            }
        }
        patient = patients.saveAndFlush(patient);
        if (created) proposeMatches(patient, facility, nationalId);
        remember(patient, facility, PatientIdentifier.RESOURCE_ID, sourceId);
        for (String[] identifier : local) remember(patient, facility, identifier[0], identifier[1]);

        for (JsonNode practitioner : resource.path("generalPractitioner")) {
            Provider provider = clinician(context, facility, practitioner);
            if (provider != null) grantIfMyChartDoctor(patient, provider);
        }
        return new Outcome(created ? "201 Created" : "200 OK", "Patient/" + patient.getId(), null);
    }

    /** Opens a review for existing records that may be this person. Never links them. */
    private void proposeMatches(Patient patient, Facility facility, String nationalId) {
        List<Patient> sameFayda = nationalId == null ? List.of()
                : patients.findByNationalId(nationalId).filter(other -> !other.getId().equals(patient.getId())).stream().toList();
        for (Patient other : sameFayda) {
            propose(patient, other, facility, "The same Fayda number was sent by " + facility.getName(), nationalId);
        }
        for (Patient other : patients.sameNameAndBirth(patient.getGivenName(), patient.getFamilyName(), patient.getDateOfBirth())) {
            if (!other.getId().equals(patient.getId()) && sameFayda.stream().noneMatch(f -> f.getId().equals(other.getId()))) {
                propose(patient, other, facility, "Same name and date of birth", nationalId);
            }
        }
    }

    private void propose(Patient patient, Patient candidate, Facility facility, String reason, String nationalId) {
        if (!matches.existsByPatient_IdAndCandidate_Id(patient.getId(), candidate.getId())) {
            matches.save(new com.MyChart.identity.IdentityMatch(patient, candidate, facility, reason, nationalId));
        }
    }

    private void remember(Patient patient, Facility facility, String system, String value) {
        Optional<PatientIdentifier> existing = identifiers.findByFacility_IdAndSystemAndValue(facility.getId(), system, value);
        if (existing.isEmpty()) {
            identifiers.save(new PatientIdentifier(patient, facility, system, value));
        } else if (!existing.get().getPatient().getId().equals(patient.getId())) {
            throw new FhirImportException("conflict", "Identifier " + system + "|" + value + " already belongs to another patient");
        }
    }

    private Patient subject(Context context, Facility facility, JsonNode resource, String field) {
        JsonNode reference = resource.path(field);
        String ref = text(reference, "reference");
        if (ref == null) throw new FhirImportException(text(resource, "resourceType") + " " + text(resource, "id") + " needs " + field + ".reference");
        JsonNode inBundle = context.resolve(ref);
        String sourceId = inBundle != null && "Patient".equals(text(inBundle, "resourceType")) ? text(inBundle, "id")
                : ref.startsWith("Patient/") ? ref.substring("Patient/".length()) : null;
        if (sourceId == null) throw new FhirImportException(field + ".reference must point to a Patient");
        return identifiers.findByFacility_IdAndSystemAndValue(facility.getId(), PatientIdentifier.RESOURCE_ID, sourceId)
                .map(PatientIdentifier::getPatient)
                .orElseThrow(() -> new FhirImportException("not-found", "Patient/" + sourceId + " has not been sent yet. Send the Patient first or in the same bundle."));
    }

    /* ---------------------------------------------------------- Practitioner */

    private Provider practitioner(Facility facility, String id, JsonNode resource) {
        String email = null;
        for (JsonNode telecom : resource.path("telecom")) {
            if ("email".equals(text(telecom, "system"))) email = text(telecom, "value");
        }
        JsonNode name = first(resource.path("name"), "official");
        String display = name == null ? null : Optional.ofNullable(text(name, "text"))
                .orElseGet(() -> String.join(" ", Optional.ofNullable(first(name.path("prefix"))).orElse(""),
                        Optional.ofNullable(first(name.path("given"))).orElse(""), Optional.ofNullable(text(name, "family")).orElse("")).trim());
        Provider mychart = email == null ? null : affiliatedDoctor(facility, email);
        if (mychart != null) return mychart;
        return shadow(facility, id, display);
    }

    /** The clinician a reference names: a MyChart doctor at this facility, or one known only to the EMR. */
    private Provider clinician(Context context, Facility facility, JsonNode reference) {
        if (reference == null || reference.isMissingNode() || reference.isNull()) return null;
        String ref = text(reference, "reference");
        String display = text(reference, "display");
        if (ref != null) {
            JsonNode inBundle = context.resolve(ref);
            if (inBundle != null && "Practitioner".equals(text(inBundle, "resourceType"))) {
                return practitioner(facility, text(inBundle, "id"), inBundle);
            }
            if (ref.startsWith("Practitioner/")) {
                String id = ref.substring("Practitioner/".length());
                return providers.findBySourceFacility_IdAndExternalId(facility.getId(), id).orElseGet(() -> shadow(facility, id, display));
            }
        }
        if (display != null) return shadow(facility, "display:" + display.toLowerCase(Locale.ROOT), display);
        return null;
    }

    private Provider affiliatedDoctor(Facility facility, String email) {
        return providers.findByAccount_Email(email.trim().toLowerCase(Locale.ROOT))
                .filter(provider -> affiliations.providersAt(facility.getId()).stream().anyMatch(p -> p.getId().equals(provider.getId())))
                .orElse(null);
    }

    private Provider shadow(Facility facility, String id, String display) {
        String name = display == null || display.isBlank() ? "Clinician at " + facility.getName() : limit(display, 120);
        Provider provider = providers.findBySourceFacility_IdAndExternalId(facility.getId(), limit(id, 160)).orElseGet(() -> {
            Provider created = new Provider();
            created.setSource(facility, limit(id, 160));
            return created;
        });
        provider.setDisplayName(name);
        return providers.save(provider);
    }

    /**
     * A MyChart doctor the EMR names for this patient gets access. The first one becomes the patient's primary
     * doctor in MyChart, who can invite the patient and manage who else has access.
     */
    private void grantIfMyChartDoctor(Patient patient, Provider provider) {
        if (provider == null || provider.getAccount() == null) return;
        if (patient.getOwner() == null) {
            patient.setOwner(provider);
            patients.save(patient);
        } else if (!patient.getOwner().getId().equals(provider.getId())
                && !grants.existsByPatient_IdAndProvider_Id(patient.getId(), provider.getId())) {
            grants.save(new PatientProviderGrant(patient, provider));
        }
    }

    /* ------------------------------------------------------- Clinical record */

    private Outcome condition(Context context, Facility facility, JsonNode resource) {
        String id = text(resource, "id");
        Patient patient = subject(context, facility, resource, "subject");
        Condition condition = conditions.findBySourceFacility_IdAndExternalId(facility.getId(), id).orElseGet(() -> {
            Condition created = new Condition();
            created.setSource(facility, id);
            return created;
        });
        same(condition.getPatient(), patient, "Condition", id);
        condition.setPatient(patient);
        String name = concept(resource.path("code"));
        if (name == null) throw new FhirImportException("Condition " + id + " needs code.text or code.coding.display");
        condition.setName(limit(name, 200));
        condition.setIcd10Code(icd10(resource.path("code")));
        String clinical = code(resource.path("clinicalStatus"));
        condition.setStatus("entered-in-error".equals(code(resource.path("verificationStatus"))) ? ConditionStatus.ENTERED_IN_ERROR
                : clinical == null || Set.of("active", "recurrence", "relapse").contains(clinical) ? ConditionStatus.ACTIVE
                : ConditionStatus.RESOLVED);
        condition.setOnsetDate(dateOf(Optional.ofNullable(text(resource, "onsetDateTime")).orElse(text(resource.path("onsetPeriod"), "start"))));
        Provider recorder = clinician(context, facility, resource.path("recorder"));
        condition.setRecordedBy(recorder);
        if (recorder != null) grantIfMyChartDoctor(patient, recorder);
        boolean created = condition.getId() == null;
        condition = conditions.save(condition);
        return new Outcome(created ? "201 Created" : "200 OK", "Condition/" + condition.getId(), null);
    }

    private Outcome allergy(Context context, Facility facility, JsonNode resource) {
        String id = text(resource, "id");
        Patient patient = subject(context, facility, resource, "patient");
        Allergy allergy = allergies.findBySourceFacility_IdAndExternalId(facility.getId(), id).orElseGet(() -> {
            Allergy created = new Allergy();
            created.setSource(facility, id);
            return created;
        });
        same(allergy.getPatient(), patient, "AllergyIntolerance", id);
        allergy.setPatient(patient);
        String substance = concept(resource.path("code"));
        if (substance == null) throw new FhirImportException("AllergyIntolerance " + id + " needs code.text");
        allergy.setSubstance(limit(substance, 120));
        JsonNode reaction = resource.path("reaction").path(0);
        allergy.setReaction(limit(concept(reaction.path("manifestation").path(0)), 200));
        String severity = Optional.ofNullable(text(reaction, "severity")).orElse(text(resource, "criticality"));
        allergy.setSeverity(switch (severity == null ? "" : severity) {
            case "severe", "high" -> AllergySeverity.SEVERE;
            case "mild", "low" -> AllergySeverity.MILD;
            default -> AllergySeverity.MODERATE;
        });
        allergy.setStatus("entered-in-error".equals(code(resource.path("verificationStatus"))) ? AllergyStatus.ENTERED_IN_ERROR
                : "active".equals(Optional.ofNullable(code(resource.path("clinicalStatus"))).orElse("active")) ? AllergyStatus.ACTIVE
                : AllergyStatus.INACTIVE);
        Provider recorder = clinician(context, facility, resource.path("recorder"));
        allergy.setRecordedBy(recorder);
        if (recorder != null) grantIfMyChartDoctor(patient, recorder);
        boolean created = allergy.getId() == null;
        allergy = allergies.save(allergy);
        return new Outcome(created ? "201 Created" : "200 OK", "AllergyIntolerance/" + allergy.getId(), null);
    }

    private Outcome medication(Context context, Facility facility, JsonNode resource) {
        String id = text(resource, "id");
        Patient patient = subject(context, facility, resource, "subject");
        Medication medication = medications.findBySourceFacility_IdAndExternalId(facility.getId(), id).orElseGet(() -> {
            Medication created = new Medication();
            created.setSource(facility, id);
            return created;
        });
        same(medication.getPatient(), patient, "MedicationRequest", id);
        medication.setPatient(patient);
        String name = concept(resource.path("medicationCodeableConcept"));
        if (name == null) name = text(resource.path("medicationReference"), "display");
        if (name == null) throw new FhirImportException("MedicationRequest " + id + " needs medicationCodeableConcept.text");
        medication.setName(limit(name, 120));
        JsonNode dosage = resource.path("dosageInstruction").path(0);
        JsonNode quantity = dosage.path("doseAndRate").path(0).path("doseQuantity");
        String dose = quantity.has("value") ? (quantity.get("value").asText() + " " + Optional.ofNullable(text(quantity, "unit")).orElse("")).trim() : "As directed";
        medication.setDose(limit(dose, 80));
        String instructions = Optional.ofNullable(text(dosage, "patientInstruction")).orElse(text(dosage, "text"));
        medication.setInstructions(limit(instructions == null ? "Take as directed by your doctor." : instructions, 300));
        LocalDate started = dateOf(text(resource, "authoredOn"));
        medication.setStartedOn(started == null ? LocalDate.now(ADDIS) : started);
        medication.setRefillsLeft(Math.max(0, Math.min(12, resource.path("dispenseRequest").path("numberOfRepeatsAllowed").asInt(0))));
        String status = text(resource, "status");
        medication.setStatus("entered-in-error".equals(status) ? MedicationStatus.ENTERED_IN_ERROR
                : "active".equals(status) || "on-hold".equals(status) || "draft".equals(status) || status == null ? MedicationStatus.ACTIVE
                : MedicationStatus.STOPPED);
        Provider prescriber = clinician(context, facility, resource.path("requester"));
        if (prescriber == null) prescriber = shadow(facility, "facility", null);
        medication.setPrescribedBy(prescriber);
        grantIfMyChartDoctor(patient, prescriber);
        boolean created = medication.getId() == null;
        medication = medications.save(medication);
        return new Outcome(created ? "201 Created" : "200 OK", "MedicationRequest/" + medication.getId(), null);
    }

    private Outcome encounter(Context context, Facility facility, JsonNode resource) {
        String id = text(resource, "id");
        Patient patient = subject(context, facility, resource, "subject");
        Encounter encounter = encounters.findBySourceFacility_IdAndExternalId(facility.getId(), id).orElseGet(() -> {
            Encounter created = new Encounter();
            created.setSource(facility, id);
            return created;
        });
        same(encounter.getPatient(), patient, "Encounter", id);
        encounter.setPatient(patient);
        Instant start = instant(text(resource.path("period"), "start"));
        if (start == null) throw new FhirImportException("Encounter " + id + " needs period.start");
        encounter.setEncounterAt(start.atZone(ADDIS).toOffsetDateTime());
        String visitType = Optional.ofNullable(concept(resource.path("type").path(0)))
                .orElse(Optional.ofNullable(text(resource.path("class"), "display")).orElse("Visit"));
        encounter.setVisitType(limit(visitType, 80));
        encounter.setStatus(switch (Optional.ofNullable(text(resource, "status")).orElse("finished")) {
            case "planned", "arrived", "triaged" -> EncounterStatus.SCHEDULED;
            case "in-progress", "onleave" -> EncounterStatus.IN_PROGRESS;
            case "cancelled", "entered-in-error" -> EncounterStatus.CANCELLED;
            default -> EncounterStatus.COMPLETED;
        });
        boolean created = encounter.getId() == null;
        encounter = encounters.save(encounter);
        return new Outcome(created ? "201 Created" : "200 OK", "Encounter/" + encounter.getId(), null);
    }

    private Outcome appointment(Context context, Facility facility, JsonNode resource) {
        String id = text(resource, "id");
        Patient patient = null;
        Provider clinician = null;
        for (JsonNode participant : resource.path("participant")) {
            JsonNode actor = participant.path("actor");
            String ref = text(actor, "reference");
            JsonNode inBundle = ref == null ? null : context.resolve(ref);
            String type = inBundle != null ? text(inBundle, "resourceType") : ref == null ? null : ref.substring(0, Math.max(0, ref.indexOf('/')));
            if ("Patient".equals(type)) patient = subject(context, facility, participant, "actor");
            else if ("Practitioner".equals(type) && clinician == null) clinician = clinician(context, facility, actor);
        }
        if (patient == null) throw new FhirImportException("Appointment " + id + " needs a participant whose actor is the Patient");
        if (clinician == null) clinician = shadow(facility, "facility", null);
        Appointment appointment = appointments.findBySourceFacility_IdAndExternalId(facility.getId(), id).orElseGet(() -> {
            Appointment created = new Appointment();
            created.setSource(facility, id);
            return created;
        });
        same(appointment.getPatient(), patient, "Appointment", id);
        Instant start = instant(text(resource, "start"));
        if (start == null) throw new FhirImportException("Appointment " + id + " needs start");
        Instant end = Optional.ofNullable(instant(text(resource, "end"))).orElse(start.plus(Duration.ofMinutes(30)));
        if (!end.isAfter(start)) throw new FhirImportException("Appointment " + id + ": end must be after start");
        appointment.setPatient(patient);
        appointment.setProvider(clinician);
        appointment.setStartsAt(start);
        appointment.setEndsAt(end);
        appointment.setStatus(switch (Optional.ofNullable(text(resource, "status")).orElse("booked")) {
            case "cancelled", "entered-in-error" -> AppointmentStatus.CANCELLED;
            case "fulfilled", "checked-in", "arrived" -> AppointmentStatus.COMPLETED;
            case "noshow" -> AppointmentStatus.NO_SHOW;
            default -> AppointmentStatus.SCHEDULED;
        });
        grantIfMyChartDoctor(patient, clinician);
        boolean created = appointment.getId() == null;
        appointment = appointments.save(appointment);
        return new Outcome(created ? "201 Created" : "200 OK", "Appointment/" + appointment.getId(), null);
    }

    /** A DiagnosticReport and its Observations become one result with one line per Observation. */
    private Outcome report(Context context, Facility facility, JsonNode resource) {
        String id = text(resource, "id");
        Patient patient = subject(context, facility, resource, "subject");
        LabResult result = results.findBySourceFacility_IdAndExternalId(facility.getId(), id).orElseGet(() -> {
            LabResult created = new LabResult();
            created.setSource(facility, id);
            return created;
        });
        same(result.getPatient(), patient, "DiagnosticReport", id);
        result.setPatient(patient);
        String name = concept(resource.path("code"));
        if (name == null) throw new FhirImportException("DiagnosticReport " + id + " needs code.text");
        result.setName(limit(name, 120));
        Instant collected = Optional.ofNullable(instant(text(resource, "effectiveDateTime")))
                .orElse(instant(text(resource.path("effectivePeriod"), "start")));
        if (collected == null) throw new FhirImportException("DiagnosticReport " + id + " needs effectiveDateTime");
        if (collected.isAfter(Instant.now().plus(Duration.ofMinutes(5)))) throw new FhirImportException("DiagnosticReport " + id + " is dated in the future");
        result.setCollectedAt(collected);
        String status = Optional.ofNullable(text(resource, "status")).orElse("final");
        result.setStatus(switch (status) {
            case "entered-in-error", "cancelled" -> LabResultStatus.ENTERED_IN_ERROR;
            case "final", "amended", "corrected", "appended" -> LabResultStatus.FINAL;
            default -> LabResultStatus.PRELIMINARY;
        });
        Provider orderer = null;
        for (JsonNode performer : resource.path("resultsInterpreter")) { orderer = clinician(context, facility, performer); break; }
        if (orderer == null) for (JsonNode performer : resource.path("performer")) { orderer = clinician(context, facility, performer); break; }
        if (orderer == null) orderer = shadow(facility, "facility", null);
        if (result.getId() == null) result.setOrderedBy(orderer);
        result.setPerformingFacility(facility);
        String conclusion = text(resource, "conclusion");
        if (conclusion != null) result.setNote(limit(conclusion, 1000));

        List<LabComponent> lines = new ArrayList<>();
        for (JsonNode ref : resource.path("result")) {
            JsonNode observation = observation(context, resource, text(ref, "reference"));
            if (observation == null) throw new FhirImportException("DiagnosticReport " + id + ": result " + text(ref, "reference") + " is not in the bundle or contained");
            lines.add(component(observation));
        }
        if (lines.isEmpty()) throw new FhirImportException("DiagnosticReport " + id + " needs at least one result Observation");
        if (lines.size() > 50) throw new FhirImportException("DiagnosticReport " + id + " has more than 50 results");
        result.getComponents().clear();
        result.getComponents().addAll(lines);
        grantIfMyChartDoctor(patient, orderer);

        boolean created = result.getId() == null;
        // Released by the facility's rule: straight away when it releases final results automatically,
        // otherwise after a doctor with access reviews it in MyChart.
        boolean release = !result.isReleased() && facility.isAutoReleaseResults() && result.getStatus() == LabResultStatus.FINAL;
        if (release) result.release(null, Instant.now());
        result = results.save(result);
        if (release) {
            notifier.patient(patient, "A new test result is ready", "A new test result from " + facility.getName() + " is ready.", "results");
        }
        return new Outcome(created ? "201 Created" : "200 OK", "DiagnosticReport/" + result.getId(), null);
    }

    private JsonNode observation(Context context, JsonNode report, String ref) {
        if (ref == null) return null;
        if (ref.startsWith("#")) {
            for (JsonNode contained : report.path("contained")) {
                if (ref.substring(1).equals(text(contained, "id"))) return contained;
            }
            return null;
        }
        JsonNode found = context.resolve(ref);
        return found != null && "Observation".equals(text(found, "resourceType")) ? found : null;
    }

    private LabComponent component(JsonNode observation) {
        String name = concept(observation.path("code"));
        if (name == null) throw new FhirImportException("Observation " + text(observation, "id") + " needs code.text");
        String value;
        String unit = null;
        JsonNode quantity = observation.path("valueQuantity");
        if (quantity.has("value")) {
            value = quantity.get("value").asText();
            unit = Optional.ofNullable(text(quantity, "unit")).orElse(text(quantity, "code"));
        } else if (observation.hasNonNull("valueString")) {
            value = observation.get("valueString").asText();
        } else if (observation.has("valueCodeableConcept")) {
            value = concept(observation.get("valueCodeableConcept"));
        } else {
            value = Optional.ofNullable(text(observation.path("dataAbsentReason"), "text")).orElse("Not reported");
        }
        if (value == null || value.isBlank()) value = "Not reported";
        JsonNode range = observation.path("referenceRange").path(0);
        BigDecimal low = decimal(range.path("low"));
        BigDecimal high = decimal(range.path("high"));
        String interpretation = code(observation.path("interpretation").path(0));
        boolean abnormal = interpretation != null && Set.of("A", "AA", "HH", "LL", "POS", "DET", "R").contains(interpretation);
        return new LabComponent(limit(name, 80), limit(value, 40), limit(unit, 20), low, high, abnormal);
    }

    /* --------------------------------------------------------------- Helpers */

    private void same(Patient existing, Patient incoming, String type, String id) {
        if (existing != null && !existing.getId().equals(incoming.getId())) {
            throw new FhirImportException("conflict", type + " " + id + " belongs to a different patient. Send a new id instead.");
        }
    }

    private ObjectNode response(String type, Outcome[] outcomes) {
        ObjectNode bundle = mapper.createObjectNode();
        bundle.put("resourceType", "Bundle");
        bundle.put("type", type);
        ArrayNode entries = bundle.putArray("entry");
        for (Outcome outcome : outcomes) {
            ObjectNode response = entries.addObject().putObject("response");
            response.put("status", outcome.status());
            if (outcome.location() != null) response.put("location", outcome.location());
            if (outcome.problem() != null) {
                ObjectNode issue = response.putObject("outcome").put("resourceType", "OperationOutcome").putArray("issue").addObject();
                issue.put("severity", "error").put("code", outcome.code()).put("diagnostics", outcome.problem());
            }
        }
        return bundle;
    }

    private static int rank(String type) {
        int index = ORDER.indexOf(type);
        return index < 0 ? ORDER.size() : index;
    }

    static String text(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode value = node.path(field);
        return value.isValueNode() && !value.isNull() ? value.asText() : null;
    }

    private static String first(JsonNode array) {
        return array.isArray() && !array.isEmpty() && array.get(0).isValueNode() ? array.get(0).asText() : null;
    }

    /** The entry with the preferred {@code use}, else the first. */
    private static JsonNode first(JsonNode array, String use) {
        if (!array.isArray() || array.isEmpty()) return null;
        for (JsonNode item : array) if (use.equals(text(item, "use"))) return item;
        return array.get(0);
    }

    private static String concept(JsonNode concept) {
        String text = text(concept, "text");
        if (text != null && !text.isBlank()) return text.trim();
        for (JsonNode coding : concept.path("coding")) {
            String display = text(coding, "display");
            if (display != null && !display.isBlank()) return display.trim();
        }
        return null;
    }

    private static String code(JsonNode concept) {
        for (JsonNode coding : concept.path("coding")) {
            String code = text(coding, "code");
            if (code != null) return code;
        }
        return null;
    }

    private static String icd10(JsonNode concept) {
        for (JsonNode coding : concept.path("coding")) {
            String system = text(coding, "system");
            String code = text(coding, "code");
            if (system != null && system.startsWith(ICD10) && code != null && ICD10_CODE.matcher(code).matches()) return code.toUpperCase(Locale.ROOT);
        }
        return null;
    }

    private static BigDecimal decimal(JsonNode quantity) {
        return quantity.has("value") && quantity.get("value").isNumber() ? quantity.get("value").decimalValue() : null;
    }

    private static LocalDate date(String value) {
        if (value == null) return null;
        try {
            return LocalDate.parse(value.length() > 10 ? value.substring(0, 10) : value);
        } catch (DateTimeParseException e) {
            throw new FhirImportException("Dates must look like 2026-12-21: " + value);
        }
    }

    /** A FHIR date or dateTime as a calendar date in Addis Ababa. */
    private static LocalDate dateOf(String value) {
        if (value == null) return null;
        if (value.length() <= 10) return date(value);
        return instant(value).atZone(ADDIS).toLocalDate();
    }

    /** A FHIR dateTime. A time without a zone is read as Addis Ababa time. */
    private static Instant instant(String value) {
        if (value == null) return null;
        try {
            if (value.length() <= 10) return LocalDate.parse(value).atStartOfDay(ADDIS).toInstant();
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException noZone) {
                return LocalDateTime.parse(value).atZone(ADDIS).toInstant();
            }
        } catch (DateTimeParseException e) {
            throw new FhirImportException("Times must look like 2026-12-21T09:30:00+03:00: " + value);
        }
    }

    private static String limit(String value, int max) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max - 1) + "…";
    }

    /** What one bundle needs to resolve references. */
    private final class Context {
        private final UUID facilityId;
        private final Map<String, JsonNode> byFullUrl;
        private final Map<String, JsonNode> byTypeAndId;

        Context(UUID facilityId, Map<String, JsonNode> byFullUrl, Map<String, JsonNode> byTypeAndId) {
            this.facilityId = facilityId;
            this.byFullUrl = byFullUrl;
            this.byTypeAndId = byTypeAndId;
        }

        /** Loaded in the current transaction (a batch runs one transaction per entry). */
        Facility facility() {
            return facilities.lock(facilityId).orElseThrow();
        }

        JsonNode resolve(String reference) {
            JsonNode found = byFullUrl.get(reference);
            return found != null ? found : byTypeAndId.get(reference);
        }
    }
}
