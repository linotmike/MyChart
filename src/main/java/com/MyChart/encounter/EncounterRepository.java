package com.MyChart.encounter;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface EncounterRepository extends JpaRepository<Encounter, UUID> {
    Page<Encounter> findByPatient_IdOrderByEncounterAtDesc(UUID patientId, Pageable pageable);

    Optional<Encounter> findByIdAndPatient_Id(UUID encounterId, UUID patientId);
}
