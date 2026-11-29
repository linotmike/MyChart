package com.MyChart.repositories;

import com.MyChart.models.DoctorReviewItem;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.util.UUID;

public interface DoctorReviewItemRepository extends JpaRepository<DoctorReviewItem, UUID> {
    interface Scope {
        UUID getProviderId();
        UUID getPatientId();
    }

    @Query("select r.provider.id as providerId, r.patient.id as patientId from DoctorReviewItem r where r.id = :id")
    Optional<Scope> findScope(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from DoctorReviewItem r where r.id = :id")
    Optional<DoctorReviewItem> findForUpdate(@Param("id") UUID id);

    @Query("""
            select r from DoctorReviewItem r where r.provider.id = :providerId
              and ((:reviewed = false and r.reviewedAt is null) or (:reviewed = true and r.reviewedAt is not null))
              and (:highOnly = false or r.priority = com.MyChart.models.ReviewPriority.HIGH)
              and (r.patient.owner = r.provider or exists
                (select g.id from PatientProviderGrant g where g.patient = r.patient and g.provider = r.provider))
              and (:staffOnly = false or exists
                (select a.id from StaffAssignment a where a.patient = r.patient
                  and a.provider = r.provider and a.staff.id = :accountId))
            order by case when r.priority = com.MyChart.models.ReviewPriority.HIGH then 0 else 1 end, r.createdAt asc
            """)
    Page<DoctorReviewItem> findScoped(@Param("providerId") UUID providerId, @Param("staffOnly") boolean staffOnly,
            @Param("accountId") UUID accountId, @Param("reviewed") boolean reviewed,
            @Param("highOnly") boolean highOnly, Pageable pageable);
}
