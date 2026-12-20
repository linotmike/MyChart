package com.MyChart.repositories;

import com.MyChart.models.MessageThread;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MessageThreadRepository extends JpaRepository<MessageThread, UUID> {
    @EntityGraph(attributePaths = {"patient", "provider"})
    List<MessageThread> findTop100ByPatient_IdOrderByLastMessageAtDesc(UUID patientId);

    @EntityGraph(attributePaths = {"patient", "provider"})
    List<MessageThread> findTop100ByProvider_IdOrderByLastMessageAtDesc(UUID providerId);
}
