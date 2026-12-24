package com.MyChart.services;

import com.MyChart.connect.PatientIdentifierRepository;
import com.MyChart.connect.SynchronizationService;
import com.MyChart.dto.ClinicalRecordDtos.AllergyResponse;
import com.MyChart.dto.ClinicalRecordDtos.ConditionResponse;
import com.MyChart.dto.ClinicalRecordDtos.MedicationResponse;
import com.MyChart.dto.EncounterResponse;
import com.MyChart.dto.LabResultDtos.LabResultResponse;
import com.MyChart.models.AppointmentStatus;
import com.MyChart.models.Facility;
import com.MyChart.models.MedicationStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One view of a patient's record from every source: what MyChart doctors entered and what each connected
 * facility sent. Entries come from the same services as each record page, so each kind of record keeps its own
 * access check, audit entry and visibility rules (patients never see unreleased results, for example).
 */
@Service
public class TimelineService {
    /** Addis Ababa: dates without a time are placed at the start of that day there. */
    private static final ZoneOffset ADDIS = ZoneOffset.ofHours(3);
    private static final int VISIT_LIMIT = 200;

    public enum Kind { HEALTH_ISSUE, ALLERGY, MEDICATION, RESULT, VISIT, APPOINTMENT }

    /**
     * One entry, newest first; entries without a date come last. {@code dateOnly} entries (health issues, medications) have a day but no time of day.
     * {@code source} is the facility that sent it, or null for entries made in MyChart.
     */
    public record Entry(Kind kind, UUID id, Instant at, boolean dateOnly, String title, String detail,
                        String status, String source) {}

    /** A facility whose system has sent records about this patient, and when it last sent anything. */
    public record Source(UUID facilityId, String name, boolean connected, Instant lastReceivedAt) {}

    public record Timeline(List<Entry> upcoming, List<Entry> entries, List<Source> sources) {}

    private final ClinicalRecordService records;
    private final LabResultService results;
    private final EncounterService encounters;
    private final AppointmentService appointments;
    private final PatientIdentifierRepository identifiers;
    private final SynchronizationService synchronization;

    public TimelineService(ClinicalRecordService records, LabResultService results, EncounterService encounters,
                           AppointmentService appointments, PatientIdentifierRepository identifiers,
                           SynchronizationService synchronization) {
        this.records = records;
        this.results = results;
        this.encounters = encounters;
        this.appointments = appointments;
        this.identifiers = identifiers;
        this.synchronization = synchronization;
    }

    /** Not read-only: each record service writes its access-log entry inside this transaction. */
    @Transactional
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    public Timeline timeline(UUID patientId) {
        List<Entry> entries = new ArrayList<>();
        for (ConditionResponse c : records.conditions(patientId)) {
            entries.add(new Entry(Kind.HEALTH_ISSUE, c.id(), startOf(c.since()), true, c.name(),
                    c.icd10Code(), c.status().name(), c.source()));
        }
        for (AllergyResponse a : records.allergies(patientId)) {
            entries.add(new Entry(Kind.ALLERGY, a.id(), a.recordedAt(), false, a.substance(),
                    a.reaction(), a.severity().name(), a.source()));
        }
        for (MedicationResponse m : records.medications(patientId)) {
            if (m.status() == MedicationStatus.ENTERED_IN_ERROR) continue;
            entries.add(new Entry(Kind.MEDICATION, m.id(), startOf(m.startedOn()), true, m.name(),
                    m.dose(), m.status().name(), m.source()));
        }
        for (LabResultResponse r : results.list(patientId)) {
            entries.add(new Entry(Kind.RESULT, r.id(), r.collectedAt(), false, r.name(),
                    r.performedAt(), r.released() ? r.status().name() : "NOT_RELEASED", r.source()));
        }
        for (EncounterResponse e : encounters.listPatientEncounters(patientId, 0, VISIT_LIMIT).content()) {
            entries.add(new Entry(Kind.VISIT, e.id(), e.encounterAt().toInstant(), false, e.visitType(),
                    null, e.status().name(), e.source()));
        }
        Instant now = Instant.now();
        List<Entry> upcoming = new ArrayList<>();
        appointments.listForPatient(patientId).forEach(a -> {
            Entry entry = new Entry(Kind.APPOINTMENT, a.id(), a.startsAt(), false, a.providerName(), null,
                    a.status().name(), a.source());
            if (a.status() == AppointmentStatus.SCHEDULED && a.startsAt().isAfter(now)) upcoming.add(entry);
            else entries.add(entry);
        });
        entries.sort(Comparator.comparing(Entry::at, Comparator.nullsFirst(Comparator.<Instant>naturalOrder())).reversed());
        upcoming.sort(Comparator.comparing(Entry::at));
        return new Timeline(upcoming, entries, sources(patientId));
    }

    private List<Source> sources(UUID patientId) {
        Map<UUID, Facility> facilities = new LinkedHashMap<>();
        identifiers.findByPatient_Id(patientId).forEach(identifier -> {
            Facility facility = identifier.getFacility();
            if (facility != null) facilities.putIfAbsent(facility.getId(), facility);
        });
        return facilities.values().stream()
                .map(f -> new Source(f.getId(), f.getName(), f.isConnected() && f.isOperational(),
                        synchronization.lastReceived(f.getId())))
                .sorted(Comparator.comparing(Source::name))
                .toList();
    }

    private static Instant startOf(LocalDate day) {
        return day == null ? null : day.atStartOfDay(ADDIS).toInstant();
    }
}
