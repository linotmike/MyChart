package com.MyChart.repositories;

import com.MyChart.models.SmsMessage;
import com.MyChart.models.SmsStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SmsMessageRepository extends JpaRepository<SmsMessage, UUID> {
    boolean existsByDedupeKey(String dedupeKey);

    boolean existsByAppointmentIdAndAppointmentStartsAt(UUID appointmentId, java.time.Instant startsAt);

    List<SmsMessage> findByStatusOrderByCreatedAtAsc(SmsStatus status, Pageable page);

    List<SmsMessage> findTop50ByPatient_IdOrderByCreatedAtDesc(UUID patientId);
}
