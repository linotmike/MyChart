package com.MyChart.identity;

import com.MyChart.connect.PatientIdentifier;
import com.MyChart.connect.PatientIdentifierRepository;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Patient;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.services.ClinicalAccess;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Platform administrators decide whether two records are the same person. They see who each record says the
 * person is and where it came from, but never clinical details.
 *
 * <p>Linking moves the newer record's entries into the existing one and records every moved row, so the link can
 * be undone exactly. Records that have their own MyChart account, bills, messages or family access are not
 * linked automatically by this tool; they need a closer look.</p>
 */
@Service
@Transactional
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class IdentityReviewService {
    /** Tables whose rows belong to one patient and can move with a link. */
    private static final List<String> MOVABLE = List.of("conditions", "allergies", "medications", "lab_results", "encounters",
            "appointments", "patient_identifiers", "facility_requests", "refill_requests", "patient_provider_grants",
            "staff_assignments", "sms_messages", "doctor_review_items");
    /** Their presence on the newer record means it is in active use and needs more than this tool. */
    private static final List<String> BLOCKING = List.of("bills", "message_threads", "patient_proxies");

    public record Side(UUID id, String givenName, String familyName, LocalDate dateOfBirth, String nationalIdLast4,
                       String phoneLast4, boolean hasAccount, List<String> registeredAt, Map<String, Integer> entries) {}

    public record MatchView(UUID id, String reason, String status, Instant createdAt, Instant decidedAt, String decisionNote,
                            boolean faydaMatches, Side newer, Side existing) {}

    private final IdentityMatchRepository matches;
    private final PatientMergeRepository merges;
    private final PatientRepository patients;
    private final PatientIdentifierRepository identifiers;
    private final com.MyChart.repositories.ProviderRepository providers;
    private final ClinicalAccess access;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public IdentityReviewService(IdentityMatchRepository matches, PatientMergeRepository merges, PatientRepository patients,
                                 PatientIdentifierRepository identifiers, com.MyChart.repositories.ProviderRepository providers,
                                 ClinicalAccess access, JdbcTemplate jdbc, ObjectMapper mapper) {
        this.providers = providers;
        this.matches = matches;
        this.merges = merges;
        this.patients = patients;
        this.identifiers = identifiers;
        this.access = access;
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<MatchView> pending() {
        return matches.findTop100ByStatusOrderByCreatedAtAsc(IdentityMatch.Status.PENDING).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<MatchView> decided() {
        return matches.findTop50ByStatusNotOrderByDecidedAtDesc(IdentityMatch.Status.PENDING).stream().map(this::view).toList();
    }

    /** The same person: the newer record's entries move into the existing one. */
    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.IDENTITY_LINK, resource = "#matchId")
    public MatchView link(UUID matchId, String note) {
        IdentityMatch match = pendingMatch(matchId);
        Patient source = patients.findByIdForUpdate(match.getPatient().getId()).orElseThrow();
        Patient target = patients.findByIdForUpdate(match.getCandidate().getId()).orElseThrow();
        if (source.getMergedIntoId() != null || target.getMergedIntoId() != null) {
            throw new ConflictException("One of these records was already linked to another. Review that first.");
        }
        if (source.getAccount() != null) {
            throw new ConflictException("The newer record has its own MyChart account. Ask the patient which account to keep before linking.");
        }
        for (String table : BLOCKING) {
            if (count(table, source.getId()) > 0) {
                throw new ConflictException("The newer record already has " + table.replace('_', ' ') + ". It needs a closer look than this tool gives.");
            }
        }

        Map<String, List<String>> moved = new LinkedHashMap<>();
        for (String table : MOVABLE) {
            String where = switch (table) {
                // Access the existing record already has is not duplicated.
                case "patient_provider_grants" -> " AND provider_id NOT IN (SELECT provider_id FROM patient_provider_grants WHERE patient_id = ?)";
                case "staff_assignments" -> " AND NOT EXISTS (SELECT 1 FROM staff_assignments t WHERE t.patient_id = ? AND t.provider_id = "
                        + "staff_assignments.provider_id AND t.staff_id = staff_assignments.staff_id)";
                default -> "";
            };
            Object[] args = where.isEmpty() ? new Object[] {source.getId()} : new Object[] {source.getId(), target.getId()};
            List<String> ids = jdbc.queryForList("SELECT CAST(id AS VARCHAR) FROM " + table + " WHERE patient_id = ?" + where, String.class, args);
            for (String id : ids) {
                jdbc.update("UPDATE " + table + " SET patient_id = ? WHERE id = CAST(? AS UUID)", target.getId(), id);
            }
            if (!ids.isEmpty()) moved.put(table, ids);
        }
        if (target.getNationalId() == null && match.getClaimedNationalId() != null && !patients.existsByNationalId(match.getClaimedNationalId())) {
            target.setNationalId(match.getClaimedNationalId());
            moved.put("national_id_added", List.of(match.getClaimedNationalId()));
        }
        if (target.getPhoneNumber() == null && source.getPhoneNumber() != null) {
            target.setPhoneNumber(source.getPhoneNumber());
            moved.put("phone_added", List.of(source.getPhoneNumber()));
        }
        if (target.getOwner() == null && source.getOwner() != null) {
            target.setOwner(source.getOwner());
            moved.put("owner_added", List.of(source.getOwner().getId().toString()));
        }
        // The linked record keeps nothing that would still show it in a doctor's list.
        if (source.getOwner() != null) {
            moved.put("source_owner", List.of(source.getOwner().getId().toString()));
            source.setOwner(null);
        }
        source.setMergedIntoId(target.getId());
        UUID actor = access.currentAccount().getId();
        merges.save(new PatientMerge(match.getId(), source.getId(), target.getId(), json(moved), actor));
        match.decide(IdentityMatch.Status.LINKED, actor, clean(note));
        // Other open reviews about the newer record are settled by this one.
        for (IdentityMatch other : matches.findByPatient_IdAndStatus(source.getId(), IdentityMatch.Status.PENDING)) {
            other.decide(IdentityMatch.Status.DISMISSED, actor, "Linked to another record");
        }
        return view(match);
    }

    /** Different people: nothing changes, and the pair is not offered again. */
    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.IDENTITY_DISMISS, resource = "#matchId")
    public MatchView dismiss(UUID matchId, String note) {
        IdentityMatch match = pendingMatch(matchId);
        match.decide(IdentityMatch.Status.DISMISSED, access.currentAccount().getId(), clean(note));
        return view(match);
    }

    /** Undoes a link: every moved row goes back, and the newer record is separate again. */
    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.IDENTITY_UNLINK, resource = "#matchId")
    public MatchView unlink(UUID matchId, String note) {
        IdentityMatch match = matches.findById(matchId).orElseThrow(() -> new ResourceNotFoundException("Match not found"));
        if (match.getStatus() != IdentityMatch.Status.LINKED) throw new ConflictException("These records are not linked");
        PatientMerge merge = merges.findFirstByMatchIdAndUnmergedAtIsNull(matchId).orElseThrow();
        Patient source = patients.findByIdForUpdate(merge.getSourceId()).orElseThrow();
        Patient target = patients.findByIdForUpdate(merge.getTargetId()).orElseThrow();
        Map<String, List<String>> moved = parse(merge.getMoved());
        for (var entry : moved.entrySet()) {
            if (!MOVABLE.contains(entry.getKey())) continue;
            for (String id : entry.getValue()) {
                jdbc.update("UPDATE " + entry.getKey() + " SET patient_id = ? WHERE id = CAST(? AS UUID) AND patient_id = ?",
                        source.getId(), id, target.getId());
            }
        }
        if (moved.containsKey("national_id_added") && moved.get("national_id_added").get(0).equals(target.getNationalId())) {
            target.setNationalId(null);
        }
        if (moved.containsKey("phone_added") && moved.get("phone_added").get(0).equals(target.getPhoneNumber())) {
            target.setPhoneNumber(null);
        }
        if (moved.containsKey("owner_added") && target.getOwner() != null
                && moved.get("owner_added").get(0).equals(target.getOwner().getId().toString())) {
            target.setOwner(null);
        }
        if (moved.containsKey("source_owner")) {
            providers.findById(UUID.fromString(moved.get("source_owner").get(0))).ifPresent(source::setOwner);
        }
        source.setMergedIntoId(null);
        UUID actor = access.currentAccount().getId();
        merge.undo(actor);
        match.decide(IdentityMatch.Status.UNLINKED, actor, clean(note));
        return view(match);
    }

    private IdentityMatch pendingMatch(UUID id) {
        IdentityMatch match = matches.findById(id).orElseThrow(() -> new ResourceNotFoundException("Match not found"));
        if (match.getStatus() != IdentityMatch.Status.PENDING) throw new ConflictException("This match was already decided");
        return match;
    }

    private MatchView view(IdentityMatch match) {
        Patient newer = match.getPatient(), existing = match.getCandidate();
        boolean faydaMatches = match.getClaimedNationalId() != null && match.getClaimedNationalId().equals(existing.getNationalId());
        return new MatchView(match.getId(), match.getReason(), match.getStatus().name(), match.getCreatedAt(), match.getDecidedAt(),
                match.getDecisionNote(), faydaMatches, side(newer, match.getClaimedNationalId()), side(existing, existing.getNationalId()));
    }

    /** Who the record says the person is: enough to decide, without clinical details. */
    private Side side(Patient patient, String nationalId) {
        List<String> places = identifiers.findByPatient_Id(patient.getId()).stream()
                .filter(identifier -> PatientIdentifier.RESOURCE_ID.equals(identifier.getSystem()))
                .map(identifier -> identifier.getFacility().getName()).distinct().toList();
        Map<String, Integer> entries = new LinkedHashMap<>();
        for (String table : List.of("conditions", "allergies", "medications", "lab_results", "encounters", "appointments")) {
            int n = count(table, patient.getId());
            if (n > 0) entries.put(table.replace('_', ' '), n);
        }
        return new Side(patient.getId(), patient.getGivenName(), patient.getFamilyName(), patient.getDateOfBirth(),
                last4(nationalId), last4(patient.getPhoneNumber()), patient.getAccount() != null,
                places.isEmpty() ? List.of("MyChart") : places, entries);
    }

    private int count(String table, UUID patientId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE patient_id = ?", Integer.class, patientId);
        return n == null ? 0 : n;
    }

    private static String last4(String value) {
        return value == null || value.length() < 4 ? null : value.substring(value.length() - 4);
    }

    private static String clean(String note) {
        if (note == null || note.isBlank()) return null;
        if (note.length() > 300) throw new BadRequestException("Keep the note under 300 characters");
        return note.trim();
    }

    private String json(Map<String, List<String>> moved) {
        try {
            return mapper.writeValueAsString(moved);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, List<String>> parse(String json) {
        try {
            return mapper.readValue(json, new TypeReference<>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
