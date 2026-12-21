package com.MyChart.repositories;

import com.MyChart.models.Encounter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface EncounterRepository extends JpaRepository<Encounter, UUID> {
    Page<Encounter> findByPatient_IdOrderByEncounterAtDesc(UUID patientId, Pageable pageable);

    Optional<Encounter> findByIdAndPatient_Id(UUID encounterId, UUID patientId);

    /** The entry a connected facility's EMR sent with this id, if any. */
    java.util.Optional<com.MyChart.models.Encounter> findBySourceFacility_IdAndExternalId(java.util.UUID facilityId, String externalId);
}
