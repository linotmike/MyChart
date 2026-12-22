package com.MyChart.identity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PatientMergeRepository extends JpaRepository<PatientMerge, UUID> {
    Optional<PatientMerge> findFirstByMatchIdAndUnmergedAtIsNull(UUID matchId);
}
