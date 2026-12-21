package com.MyChart.repositories;

import com.MyChart.models.Allergy;
import com.MyChart.models.AllergyStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AllergyRepository extends JpaRepository<Allergy, UUID> {
    List<Allergy> findByPatient_IdAndStatusOrderBySubstanceAsc(UUID patientId, AllergyStatus status);

    Optional<Allergy> findByIdAndPatient_Id(UUID id, UUID patientId);

    boolean existsByPatient_IdAndStatusAndSubstanceIgnoreCase(UUID patientId, AllergyStatus status, String substance);

    /** The entry a connected facility's EMR sent with this id, if any. */
    java.util.Optional<com.MyChart.models.Allergy> findBySourceFacility_IdAndExternalId(java.util.UUID facilityId, String externalId);
}
