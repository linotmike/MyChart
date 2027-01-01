package com.MyChart.datarights;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface RecordRequestRepository extends JpaRepository<RecordRequest, UUID> {
    List<RecordRequest> findTop50ByPatient_IdOrderByCreatedAtDesc(UUID patientId);

    boolean existsByPatient_IdAndKindAndStatus(UUID patientId, RecordRequest.Kind kind, RecordRequest.Status status);

    long countByPatient_IdAndStatus(UUID patientId, RecordRequest.Status status);

    @Query("""
            select r from RecordRequest r join fetch r.patient where r.status = com.MyChart.datarights.RecordRequest.Status.OPEN
              and r.kind = com.MyChart.datarights.RecordRequest.Kind.CORRECTION and r.provider.id = :providerId
            order by r.createdAt asc
            """)
    List<RecordRequest> openForDoctor(@Param("providerId") UUID providerId);

    /** What MyChart administrators answer: account closures, and corrections for patients with no primary doctor. */
    @Query("""
            select r from RecordRequest r join fetch r.patient where r.status = com.MyChart.datarights.RecordRequest.Status.OPEN
              and (r.kind = com.MyChart.datarights.RecordRequest.Kind.CLOSE_ACCOUNT or r.provider is null)
            order by r.createdAt asc
            """)
    List<RecordRequest> openForAdministrators();
}
