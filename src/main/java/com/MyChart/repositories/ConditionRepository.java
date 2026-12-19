package com.MyChart.repositories;

import com.MyChart.models.Condition;
import com.MyChart.models.ConditionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConditionRepository extends JpaRepository<Condition, UUID> {
    List<Condition> findByPatient_IdAndStatusInOrderByRecordedAtDesc(UUID patientId, Collection<ConditionStatus> statuses);

    Optional<Condition> findByIdAndPatient_Id(UUID id, UUID patientId);
}
