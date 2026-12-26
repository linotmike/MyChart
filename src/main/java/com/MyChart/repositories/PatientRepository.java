package com.MyChart.repositories;

import com.MyChart.models.Patient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

public interface PatientRepository extends JpaRepository<Patient, UUID> {
    // The owner check is a subquery: a path such as p.owner.account would join the owner and drop every patient
    // without a primary doctor, even for the doctors the record is shared with.
    String VISIBILITY = """
            p.account.id = :accountId
            or exists (select o.id from Provider o where o = p.owner and o.account.id = :accountId)
            or exists (select x.id from PatientProxy x where x.patient = p and x.proxyAccount.id = :accountId
                       and x.acceptedAt is not null and x.revokedAt is null)
            or exists (select g.id from PatientProviderGrant g
                       where g.patient = p and g.provider.account.id = :accountId)
            or exists (select a.id from StaffAssignment a, StaffMembership m
                       where a.patient = p and a.staff.id = :accountId
                         and m.staff = a.staff and m.provider = a.provider
                         and m.provider.account.enabled = true
                         and (p.owner = a.provider or exists
                           (select g.id from PatientProviderGrant g where g.patient = p and g.provider = a.provider)))
            """;

    @Query("select p from Patient p where " + VISIBILITY)
    Page<Patient> findVisible(@Param("accountId") UUID accountId, Pageable pageable);

    @Query("""
            select p from Patient p where (
            """ + VISIBILITY + """
            ) and (:search = '' or
              locate(:search, lower(replace(replace(concat(p.givenName, p.familyName), ' ', ''), '-', ''))) > 0
              or locate(:search, p.nationalId) > 0 or locate(:phoneSearch, p.phoneNumber) > 0)
            and (:providerId is null or (
              (p.owner.id = :providerId or exists
                (select g.id from PatientProviderGrant g where g.patient = p and g.provider.id = :providerId))
              and (:staffOnly = false or exists
                (select a.id from StaffAssignment a where a.patient = p
                  and a.provider.id = :providerId and a.staff.id = :accountId))))
            """)
    Page<Patient> searchVisible(@Param("accountId") UUID accountId, @Param("search") String search,
            @Param("phoneSearch") String phoneSearch, @Param("providerId") UUID providerId,
            @Param("staffOnly") boolean staffOnly, Pageable pageable);

    @Query("select count(p) > 0 from Patient p where p.id = :patientId and (" + VISIBILITY + ")")
    boolean existsVisible(@Param("patientId") UUID patientId, @Param("accountId") UUID accountId);

    Optional<Patient> findByAccount_Id(UUID accountId);

    /** The patient's own record, and every record they hold active family access to. */
    String ACTS_FOR = """
            p.account.id = :accountId
            or exists (select x.id from PatientProxy x where x.patient = p and x.proxyAccount.id = :accountId
                       and x.acceptedAt is not null and x.revokedAt is null)
            """;

    @Query("select p from Patient p where " + ACTS_FOR + " order by p.givenName")
    java.util.List<Patient> findActedFor(@Param("accountId") UUID accountId);

    @Query("select count(p) > 0 from Patient p where p.id = :patientId and (" + ACTS_FOR + ")")
    boolean existsActedFor(@Param("patientId") UUID patientId, @Param("accountId") UUID accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Patient p where p.id = :id")
    Optional<Patient> findByIdForUpdate(@Param("id") UUID id);

    boolean existsByNationalId(String nationalId);

    Optional<Patient> findByNationalId(String nationalId);

    boolean existsByNationalIdAndIdNot(String nationalId, UUID id);

    boolean existsByPhoneNumberAndDateOfBirth(String phoneNumber, java.time.LocalDate dateOfBirth);

    /** Records with the same name and date of birth: possible duplicates to review, never proof. */
    @Query("""
            select p from Patient p where p.mergedIntoId is null and p.dateOfBirth = :dateOfBirth
              and lower(p.givenName) = lower(:givenName) and lower(p.familyName) = lower(:familyName)""")
    java.util.List<Patient> sameNameAndBirth(@Param("givenName") String givenName, @Param("familyName") String familyName,
                                             @Param("dateOfBirth") java.time.LocalDate dateOfBirth);
}
