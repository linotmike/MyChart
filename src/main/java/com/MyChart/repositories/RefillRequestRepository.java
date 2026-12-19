package com.MyChart.repositories;

import com.MyChart.models.RefillRequest;
import com.MyChart.models.RefillStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RefillRequestRepository extends JpaRepository<RefillRequest, UUID> {
    List<RefillRequest> findByPatientIdOrderByRequestedAtDesc(UUID patientId);

    boolean existsByMedication_IdAndStatus(UUID medicationId, RefillStatus status);
}
