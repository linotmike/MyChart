package com.MyChart.repositories;

import com.MyChart.models.AccessEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

import java.util.UUID;

/** Insert and read only: the log offers no update or delete methods. */
public interface AccessEventRepository extends Repository<AccessEvent, UUID> {
    AccessEvent save(AccessEvent event);

    Page<AccessEvent> findByPatientIdOrderByOccurredAtDesc(UUID patientId, Pageable pageable);

    /**
     * Investigation search. Each filter has an "any" switch rather than a null value, because PostgreSQL cannot
     * type a null parameter in {@code :x is null}.
     */
    @org.springframework.data.jpa.repository.Query("""
            select e from AccessEvent e
            where e.occurredAt >= :from and e.occurredAt < :to
              and (:anyActor = true or lower(e.actorEmail) = :actor)
              and (:anyPatient = true or e.patientId = :patient)
              and (:anyAction = true or e.action = :action)
              and (:anyOutcome = true or e.outcome = :outcome)
            order by e.occurredAt desc
            """)
    Page<AccessEvent> search(@org.springframework.data.repository.query.Param("from") java.time.Instant from,
                             @org.springframework.data.repository.query.Param("to") java.time.Instant to,
                             @org.springframework.data.repository.query.Param("anyActor") boolean anyActor,
                             @org.springframework.data.repository.query.Param("actor") String actor,
                             @org.springframework.data.repository.query.Param("anyPatient") boolean anyPatient,
                             @org.springframework.data.repository.query.Param("patient") UUID patient,
                             @org.springframework.data.repository.query.Param("anyAction") boolean anyAction,
                             @org.springframework.data.repository.query.Param("action") com.MyChart.models.AccessAction action,
                             @org.springframework.data.repository.query.Param("anyOutcome") boolean anyOutcome,
                             @org.springframework.data.repository.query.Param("outcome") com.MyChart.models.AccessOutcome outcome,
                             Pageable pageable);
}
