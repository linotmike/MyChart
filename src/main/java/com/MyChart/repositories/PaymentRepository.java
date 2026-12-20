package com.MyChart.repositories;

import com.MyChart.models.Payment;
import com.MyChart.models.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    Optional<Payment> findByTxRef(String txRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p join fetch p.bill where p.txRef = :txRef")
    Optional<Payment> lockByTxRef(@Param("txRef") String txRef);

    Optional<Payment> findFirstByBill_IdAndStatusOrderByCreatedAtDesc(UUID billId, PaymentStatus status);
}
