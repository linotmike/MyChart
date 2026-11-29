package com.MyChart.repositories;

import com.MyChart.models.PatientProviderGrant;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface PatientProviderGrantRepository extends JpaRepository<PatientProviderGrant, UUID> {
    boolean existsByPatient_IdAndProvider_Id(UUID patientId, UUID providerId);
    List<PatientProviderGrant> findByPatient_Id(UUID patientId);
    long deleteByPatient_IdAndProvider_Id(UUID patientId, UUID providerId);
}
