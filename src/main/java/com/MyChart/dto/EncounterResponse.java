package com.MyChart.dto;

import com.MyChart.models.Encounter;
import com.MyChart.models.EncounterStatus;
import java.time.OffsetDateTime;
import java.util.UUID;

public record EncounterResponse(
        UUID id,
        UUID patientId,
        OffsetDateTime encounterAt,
        String visitType,
        EncounterStatus status,
        String source
) {
    public static EncounterResponse from(Encounter encounter) {
        return new EncounterResponse(
                encounter.getId(),
                encounter.getPatient().getId(),
                encounter.getEncounterAt(),
                encounter.getVisitType(),
                encounter.getStatus(),
                ClinicalRecordDtos.sourceName(encounter.getSourceFacility())
        );
    }
}
