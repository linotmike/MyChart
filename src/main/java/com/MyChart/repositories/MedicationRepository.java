package com.MyChart.repositories;

import com.MyChart.models.Medication;
import com.MyChart.models.MedicationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MedicationRepository extends JpaRepository<Medication, UUID> {
    List<Medication> findByPatient_IdAndStatusInOrderByStartedOnDesc(UUID patientId, Collection<MedicationStatus> statuses);

    Optional<Medication> findByIdAndPatient_Id(UUID id, UUID patientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Medication m where m.id = :id and m.patient.id = :patientId")
    Optional<Medication> findForUpdate(@Param("id") UUID id, @Param("patientId") UUID patientId);

    /** The entry a connected facility's EMR sent with this id, if any. */
    java.util.Optional<com.MyChart.models.Medication> findBySourceFacility_IdAndExternalId(java.util.UUID facilityId, String externalId);
}
