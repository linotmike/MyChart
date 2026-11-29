package com.MyChart.repositories;

import com.MyChart.models.StaffAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface StaffAssignmentRepository extends JpaRepository<StaffAssignment, UUID> {
    boolean existsByPatient_IdAndProvider_IdAndStaff_Id(UUID patientId, UUID providerId, UUID staffId);
    long deleteByPatient_IdAndProvider_IdAndStaff_Id(UUID patientId, UUID providerId, UUID staffId);
    long deleteByPatient_IdAndProvider_Id(UUID patientId, UUID providerId);
    long deleteByProvider_IdAndStaff_Id(UUID providerId, UUID staffId);
}
