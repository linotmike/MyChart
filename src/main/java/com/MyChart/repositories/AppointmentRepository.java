package com.MyChart.repositories;

import com.MyChart.models.Appointment;
import com.MyChart.models.AppointmentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    List<Appointment> findByPatient_IdOrderByStartsAtDesc(UUID patientId);

    List<Appointment> findByProvider_IdOrderByStartsAtAsc(UUID providerId);

    List<Appointment> findByProvider_IdAndStatusAndStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAtAsc(
            UUID providerId, AppointmentStatus status, Instant from, Instant until);

    List<Appointment> findByProvider_IdAndLastChangeIsNotNullAndLastChangedAtGreaterThanEqualOrderByLastChangedAtDesc(
            UUID providerId, Instant since);

    List<Appointment> findByProvider_IdAndStatusAndStartsAtLessThanAndEndsAtGreaterThan(
            UUID providerId,
            AppointmentStatus status,
            Instant dayEnd,
            Instant dayStart
    );

    Optional<Appointment> findByIdAndPatient_Id(UUID appointmentId, UUID patientId);

    @Query("select a.provider.id from Appointment a where a.id = :id and a.patient.id = :patientId")
    Optional<UUID> findProviderId(@Param("id") UUID id, @Param("patientId") UUID patientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id and a.patient.id = :patientId")
    Optional<Appointment> findForUpdate(@Param("id") UUID id, @Param("patientId") UUID patientId);

    @Query("""
            select count(a) > 0 from Appointment a where a.provider.id = :providerId
              and a.id <> :appointmentId and a.status = com.MyChart.models.AppointmentStatus.SCHEDULED
              and a.startsAt < :endsAt and a.endsAt > :startsAt
            """)
    boolean existsScheduledOverlapExcluding(@Param("providerId") UUID providerId,
            @Param("startsAt") Instant startsAt, @Param("endsAt") Instant endsAt,
            @Param("appointmentId") UUID appointmentId);

    @Query("""
            select count(a) > 0 from Appointment a
            where a.provider.id = :providerId
              and a.status = com.MyChart.models.AppointmentStatus.SCHEDULED
              and a.startsAt < :endsAt
              and a.endsAt > :startsAt
            """)
    boolean existsScheduledOverlap(
            @Param("providerId") UUID providerId,
            @Param("startsAt") Instant startsAt,
            @Param("endsAt") Instant endsAt
    );

    /** Booked visits starting in the window, for patients who agreed to texts. */
    @Query("""
            select a from Appointment a join fetch a.patient p
            where a.status = com.MyChart.models.AppointmentStatus.SCHEDULED
              and a.startsAt > :from and a.startsAt <= :to
              and p.smsOptIn = true and p.phoneNumber is not null""")
    List<Appointment> remindable(@Param("from") java.time.Instant from, @Param("to") java.time.Instant to);

    /** The entry a connected facility's EMR sent with this id, if any. */
    java.util.Optional<com.MyChart.models.Appointment> findBySourceFacility_IdAndExternalId(java.util.UUID facilityId, String externalId);
}
