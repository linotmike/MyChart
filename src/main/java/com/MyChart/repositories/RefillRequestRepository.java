package com.MyChart.repositories;

import com.MyChart.models.RefillRequest;
import com.MyChart.models.RefillStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RefillRequestRepository extends JpaRepository<RefillRequest, UUID> {
    List<RefillRequest> findByPatientIdOrderByRequestedAtDesc(UUID patientId);

    boolean existsByMedication_IdAndStatus(UUID medicationId, RefillStatus status);

    java.util.Optional<RefillRequest> findByIdAndPatientId(UUID id, UUID patientId);

    @org.springframework.data.jpa.repository.Query("select r.medication.id from RefillRequest r where r.id = :id and r.patientId = :patientId")
    java.util.Optional<UUID> findMedicationId(@org.springframework.data.repository.query.Param("id") UUID id,
            @org.springframework.data.repository.query.Param("patientId") UUID patientId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select r from RefillRequest r where r.id = :id and r.patientId = :patientId")
    java.util.Optional<RefillRequest> findForUpdate(@org.springframework.data.repository.query.Param("id") UUID id,
            @org.springframework.data.repository.query.Param("patientId") UUID patientId);

    /** Pending requests from every patient this provider owns or has been granted. Oldest first: first come, first served. */
    @org.springframework.data.jpa.repository.Query("""
            select r from RefillRequest r join fetch r.medication m join fetch m.patient p
            where r.status = com.MyChart.models.RefillStatus.PENDING
              and m.sourceFacility is null
              and (p.owner.id = :providerId or exists (
                  select g.id from PatientProviderGrant g where g.patient = p and g.provider.id = :providerId))
            order by r.requestedAt asc""")
    List<RefillRequest> pendingFor(@org.springframework.data.repository.query.Param("providerId") UUID providerId);
}
