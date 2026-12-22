package com.MyChart.identity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IdentityMatchRepository extends JpaRepository<IdentityMatch, UUID> {
    List<IdentityMatch> findTop100ByStatusOrderByCreatedAtAsc(IdentityMatch.Status status);

    List<IdentityMatch> findTop50ByStatusNotOrderByDecidedAtDesc(IdentityMatch.Status status);

    boolean existsByPatient_IdAndCandidate_Id(UUID patientId, UUID candidateId);

    List<IdentityMatch> findByPatient_IdAndStatus(UUID patientId, IdentityMatch.Status status);
}
