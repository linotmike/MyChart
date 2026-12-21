package com.MyChart.connect;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PatientIdentifierRepository extends JpaRepository<PatientIdentifier, UUID> {
    Optional<PatientIdentifier> findByFacility_IdAndSystemAndValue(UUID facilityId, String system, String value);

    List<PatientIdentifier> findByPatient_Id(UUID patientId);

    boolean existsByPatient_IdAndFacility_Id(UUID patientId, UUID facilityId);
}
