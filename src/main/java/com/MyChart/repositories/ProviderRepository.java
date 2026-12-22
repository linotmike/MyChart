package com.MyChart.repositories;

import com.MyChart.models.Provider;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProviderRepository extends JpaRepository<Provider, UUID> {

    List<Provider> findAllByOrderByDisplayNameAsc();

    Optional<Provider> findByAccount_Email(String email);

    List<Provider> findByAccount_EnabledTrueAndAccount_RoleOrderByDisplayNameAsc(
            com.MyChart.models.AccountRole role);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Provider p where p.id = :id")
    Optional<Provider> findByIdForUpdate(@Param("id") UUID id);

    /** The entry a connected facility's EMR sent with this id, if any. */
    java.util.Optional<com.MyChart.models.Provider> findBySourceFacility_IdAndExternalId(java.util.UUID facilityId, String externalId);
}
