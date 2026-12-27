package com.MyChart.pharmacy;

import com.MyChart.models.Facility;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PharmacyOrderRepository extends JpaRepository<PharmacyOrder, UUID> {
    @Query(value = "select nextval('prescription_serial_seq')", nativeQuery = true)
    long nextSerial();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PharmacyOrder o where o.id = :id")
    Optional<PharmacyOrder> lock(@Param("id") UUID id);

    List<PharmacyOrder> findByPatient_IdOrderBySentAtDesc(UUID patientId);

    boolean existsByOpenMedicationId(UUID medicationId);

    boolean existsByMedication_IdAndStatus(UUID medicationId, PharmacyOrderStatus status);

    @Query("""
            select o from PharmacyOrder o join fetch o.patient where o.pharmacy.id = :pharmacyId and o.status in :statuses
            order by o.sentAt
            """)
    List<PharmacyOrder> queue(@Param("pharmacyId") UUID pharmacyId, @Param("statuses") Collection<PharmacyOrderStatus> statuses);

    /** Active pharmacies with a licence number on file, the only ones that can receive prescriptions. */
    @Query("""
            select f from Facility f where f.type = com.MyChart.models.FacilityType.PHARMACY
              and f.status = com.MyChart.models.FacilityStatus.ACTIVE and f.licenseNumber is not null and f.licenseNumber <> ''
              and (:search = '' or lower(f.name) like :search or lower(f.city) like :search or lower(coalesce(f.subCity, '')) like :search)
            order by f.name
            """)
    List<Facility> pharmacies(@Param("search") String search);

    /** Pharmacies where this account is an active pharmacist or administrator of an active organization. */
    @Query("""
            select f from Facility f, OrganizationMember m where f.type = com.MyChart.models.FacilityType.PHARMACY
              and f.status = com.MyChart.models.FacilityStatus.ACTIVE and f.organization = m.organization
              and m.account.id = :accountId and m.active = true and m.account.enabled = true
              and m.organization.status = com.MyChart.models.FacilityStatus.ACTIVE
              and m.role in (com.MyChart.organizations.OrganizationRole.PHARMACIST, com.MyChart.organizations.OrganizationRole.ADMIN)
            order by f.name
            """)
    List<Facility> workplaces(@Param("accountId") UUID accountId);

    @Query("""
            select count(m) > 0 from Facility f, OrganizationMember m where f.id = :pharmacyId
              and f.type = com.MyChart.models.FacilityType.PHARMACY and f.status = com.MyChart.models.FacilityStatus.ACTIVE
              and f.organization = m.organization and m.account.id = :accountId and m.active = true and m.account.enabled = true
              and m.organization.status = com.MyChart.models.FacilityStatus.ACTIVE
              and m.role in :roles
            """)
    boolean worksAt(@Param("pharmacyId") UUID pharmacyId, @Param("accountId") UUID accountId,
                    @Param("roles") Collection<com.MyChart.organizations.OrganizationRole> roles);
}
