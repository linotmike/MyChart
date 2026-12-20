package com.MyChart.repositories;

import com.MyChart.models.PatientProxy;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PatientProxyRepository extends JpaRepository<PatientProxy, UUID> {
    @EntityGraph(attributePaths = "proxyAccount")
    List<PatientProxy> findByPatient_IdOrderByInvitedAtDesc(UUID patientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from PatientProxy x join fetch x.patient where x.tokenHash = :hash")
    Optional<PatientProxy> lockByTokenHash(@Param("hash") String hash);

    Optional<PatientProxy> findByIdAndPatient_Id(UUID id, UUID patientId);

    @Query("""
            select count(x) > 0 from PatientProxy x where x.patient.id = :patientId and x.proxyAccount.id = :accountId
              and x.acceptedAt is not null and x.revokedAt is null""")
    boolean existsActive(@Param("patientId") UUID patientId, @Param("accountId") UUID accountId);
}
