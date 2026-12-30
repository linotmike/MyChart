package com.MyChart.queue;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QueueEntryRepository extends JpaRepository<QueueEntry, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select q from QueueEntry q where q.id = :id")
    Optional<QueueEntry> lock(@Param("id") UUID id);

    @Query("select coalesce(max(q.queueNumber), 0) from QueueEntry q where q.facility.id = :facilityId and q.queueDate = :day")
    int lastNumber(@Param("facilityId") UUID facilityId, @Param("day") LocalDate day);

    boolean existsByFacility_IdAndQueueDateAndPatient_IdAndStatusIn(UUID facilityId, LocalDate day, UUID patientId,
                                                                    Collection<QueueStatus> statuses);

    @Query("""
            select q from QueueEntry q join fetch q.patient where q.facility.id = :facilityId and q.queueDate = :day
            order by q.queueNumber
            """)
    List<QueueEntry> day(@Param("facilityId") UUID facilityId, @Param("day") LocalDate day);

    List<QueueEntry> findByPatient_IdAndOrganization_IdOrderByCheckedInAtDesc(UUID patientId, UUID organizationId);
}
