package com.MyChart.frontdesk;

import com.MyChart.models.Appointment;
import com.MyChart.models.Payment;
import com.MyChart.models.Provider;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PatientRegistrationRepository extends JpaRepository<PatientRegistration, UUID> {
    /** An active front desk or administrator member of an active organization, with an enabled doctor or staff account. */
    String FRONT_DESK_MEMBER = """
            exists (select m.id from OrganizationMember m where m.organization = %s and m.account.id = :accountId
              and m.active = true and m.account.enabled = true
              and m.organization.status = com.MyChart.models.FacilityStatus.ACTIVE
              and m.role in (com.MyChart.organizations.OrganizationRole.ADMIN, com.MyChart.organizations.OrganizationRole.FRONT_DESK)
              and m.account.role in (com.MyChart.models.AccountRole.PROVIDER, com.MyChart.models.AccountRole.STAFF))
            """;
    /** The doctor works at an active facility of the organization. */
    String DOCTOR_AT = """
            exists (select a.providerId from ProviderFacilityAffiliation a, Facility f where a.providerId = :providerId
              and a.facilityId = f.id and f.organization = %s and f.status = com.MyChart.models.FacilityStatus.ACTIVE)
            """;

    Optional<PatientRegistration> findByPatient_IdAndOrganization_Id(UUID patientId, UUID organizationId);

    boolean existsByOrganization_IdAndHospitalNumberIgnoreCase(UUID organizationId, String hospitalNumber);

    @Query("select count(r) > 0 from PatientRegistration r where r.patient.id = :patientId and "
            + FRONT_DESK_MEMBER.formatted("r.organization"))
    boolean frontDeskFor(@Param("patientId") UUID patientId, @Param("accountId") UUID accountId);

    @Query("select count(r) > 0 from PatientRegistration r where r.patient.id = :patientId and "
            + FRONT_DESK_MEMBER.formatted("r.organization") + " and " + DOCTOR_AT.formatted("r.organization"))
    boolean frontDeskCanBook(@Param("patientId") UUID patientId, @Param("providerId") UUID providerId,
                             @Param("accountId") UUID accountId);

    @Query("select count(o) > 0 from Organization o where " + FRONT_DESK_MEMBER.formatted("o") + " and " + DOCTOR_AT.formatted("o"))
    boolean frontDeskForDoctor(@Param("providerId") UUID providerId, @Param("accountId") UUID accountId);

    @Query("select count(o) > 0 from Organization o where o.id = :organizationId and " + FRONT_DESK_MEMBER.formatted("o"))
    boolean frontDeskAt(@Param("organizationId") UUID organizationId, @Param("accountId") UUID accountId);

    @Query("""
            select distinct p from Provider p, ProviderFacilityAffiliation a, Facility f
            where a.providerId = p.id and a.facilityId = f.id and f.organization.id = :organizationId
              and f.status = com.MyChart.models.FacilityStatus.ACTIVE
              and p.account.enabled = true and p.account.role = com.MyChart.models.AccountRole.PROVIDER
            order by p.displayName
            """)
    List<Provider> doctorsAt(@Param("organizationId") UUID organizationId);

    @Query("""
            select r from PatientRegistration r join fetch r.patient p where r.organization.id = :organizationId
              and (:search = '' or lower(p.givenName) like :search or lower(p.familyName) like :search
                or lower(concat(p.givenName, ' ', p.familyName)) like :search
                or (:phone <> '' and p.phoneNumber = :phone) or (:nationalId <> '' and p.nationalId = :nationalId)
                or lower(r.hospitalNumber) = :exact)
            order by r.registeredAt desc
            """)
    List<PatientRegistration> search(@Param("organizationId") UUID organizationId, @Param("search") String search,
                                     @Param("exact") String exact, @Param("phone") String phone,
                                     @Param("nationalId") String nationalId, Pageable page);

    /** Appointments on a day for patients registered here, with doctors who work here. */
    @Query("""
            select a from Appointment a, PatientRegistration r
            where r.patient = a.patient and r.organization.id = :organizationId
              and a.startsAt >= :from and a.startsAt < :to
              and exists (select af.providerId from ProviderFacilityAffiliation af, Facility f where af.providerId = a.provider.id
                and af.facilityId = f.id and f.organization.id = :organizationId)
            order by a.startsAt, a.provider.displayName
            """)
    List<Appointment> schedule(@Param("organizationId") UUID organizationId, @Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select a from Appointment a where a.patient.id = :patientId
              and exists (select af.providerId from ProviderFacilityAffiliation af, Facility f where af.providerId = a.provider.id
                and af.facilityId = f.id and f.organization.id = :organizationId)
            order by a.startsAt desc
            """)
    List<Appointment> appointmentsHere(@Param("patientId") UUID patientId, @Param("organizationId") UUID organizationId,
                                       Pageable page);

    /** Cash and card payments taken at this organization's counters during a period. */
    @Query("""
            select p from Payment p join fetch p.bill b join fetch b.patient
            where p.gateway = 'counter' and p.completedAt >= :from and p.completedAt < :to
              and b.facility.organization.id = :organizationId
            order by p.completedAt
            """)
    List<Payment> counterPayments(@Param("organizationId") UUID organizationId, @Param("from") Instant from,
                                  @Param("to") Instant to);
}
