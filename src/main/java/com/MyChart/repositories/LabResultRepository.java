package com.MyChart.repositories;

import com.MyChart.models.LabResult;
import com.MyChart.models.LabResultStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LabResultRepository extends JpaRepository<LabResult, UUID> {
    @EntityGraph(attributePaths = {"orderedBy", "performingFacility", "components"})
    List<LabResult> findByPatient_IdAndStatusNotOrderByCollectedAtDesc(UUID patientId, LabResultStatus status);

    @EntityGraph(attributePaths = {"orderedBy", "performingFacility", "components"})
    Optional<LabResult> findByIdAndPatient_Id(UUID id, UUID patientId);

    /** The entry a connected facility's EMR sent with this id, if any. */
    java.util.Optional<com.MyChart.models.LabResult> findBySourceFacility_IdAndExternalId(java.util.UUID facilityId, String externalId);
}
