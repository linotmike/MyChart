package com.MyChart.repositories;

import com.MyChart.models.Bill;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillRepository extends JpaRepository<Bill, UUID> {
    @EntityGraph(attributePaths = "facility")
    List<Bill> findByPatient_IdOrderByServiceDateDescCreatedAtDesc(UUID patientId);

    Optional<Bill> findByIdAndPatient_Id(UUID id, UUID patientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Bill b where b.id = :id")
    Optional<Bill> lock(@Param("id") UUID id);

    @Query(value = "select nextval('receipt_number_seq')", nativeQuery = true)
    long nextReceiptNumber();
}
