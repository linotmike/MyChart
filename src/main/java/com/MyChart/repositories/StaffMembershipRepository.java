package com.MyChart.repositories;

import com.MyChart.models.StaffMembership;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface StaffMembershipRepository extends JpaRepository<StaffMembership, UUID> {
    boolean existsByProvider_IdAndStaff_Id(UUID providerId, UUID staffId);
    List<StaffMembership> findByProvider_Id(UUID providerId);
    List<StaffMembership> findByStaff_Id(UUID staffId);
    long deleteByProvider_IdAndStaff_Id(UUID providerId, UUID staffId);
}
