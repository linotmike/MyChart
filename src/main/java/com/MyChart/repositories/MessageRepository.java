package com.MyChart.repositories;

import com.MyChart.models.Message;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MessageRepository extends JpaRepository<Message, UUID> {
    List<Message> findByThread_IdOrderBySentAtAsc(UUID threadId);

    Optional<Message> findFirstByThread_IdOrderBySentAtDesc(UUID threadId);
}
