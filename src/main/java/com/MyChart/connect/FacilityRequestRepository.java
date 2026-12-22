package com.MyChart.connect;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FacilityRequestRepository extends JpaRepository<FacilityRequest, UUID> {
    List<FacilityRequest> findTop100ByFacility_IdAndStatusInOrderByCreatedAtAsc(UUID facilityId, Collection<FacilityRequest.Status> statuses);

    List<FacilityRequest> findByPatient_IdOrderByCreatedAtDesc(UUID patientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from FacilityRequest r where r.id = :id and r.facility.id = :facilityId")
    Optional<FacilityRequest> findForUpdate(UUID id, UUID facilityId);

    Optional<FacilityRequest> findByIdAndFacility_Id(UUID id, UUID facilityId);

    boolean existsByAppointment_IdAndKindAndStatusIn(UUID appointmentId, FacilityRequest.Kind kind, Collection<FacilityRequest.Status> statuses);
}
