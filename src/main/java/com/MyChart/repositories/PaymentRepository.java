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

    /** Payments the gateway has not settled yet, and recently replaced checkouts that might still be paid late. */
    @Query("""
            select p.txRef from Payment p
            where (p.status = com.MyChart.models.PaymentStatus.PENDING and p.createdAt < :startedBefore
                   or p.status = com.MyChart.models.PaymentStatus.EXPIRED and p.createdAt > :expiredSince)
              and (p.lastCheckedAt is null or p.lastCheckedAt < :checkedBefore)
            order by p.lastCheckedAt asc nulls first, p.createdAt asc""")
    java.util.List<String> dueForCheck(@Param("startedBefore") java.time.Instant startedBefore,
                                       @Param("expiredSince") java.time.Instant expiredSince,
                                       @Param("checkedBefore") java.time.Instant checkedBefore,
                                       org.springframework.data.domain.Pageable page);

    java.util.List<Payment> findByBill_Patient_IdOrderByCreatedAtDesc(UUID patientId);
}
