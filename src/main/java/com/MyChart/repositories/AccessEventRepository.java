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
}
