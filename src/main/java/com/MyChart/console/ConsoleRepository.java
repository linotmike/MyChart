package com.MyChart.console;

import com.MyChart.models.AccessEvent;
import com.MyChart.queue.QueueEntry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Read-only figures for a hospital administrator's console, always scoped to one organization. */
public interface ConsoleRepository extends Repository<QueueEntry, UUID> {
    @Query("select q from QueueEntry q join fetch q.patient where q.organization.id = :organizationId and q.queueDate = :day order by q.queueNumber")
    List<QueueEntry> queueOn(@Param("organizationId") UUID organizationId, @Param("day") LocalDate day);

    @Query("""
            select q.provider.id, count(q) from QueueEntry q where q.organization.id = :organizationId
              and q.status = com.MyChart.queue.QueueStatus.DONE and q.finishedAt >= :from group by q.provider.id
            """)
    List<Object[]> seenByDoctorSince(@Param("organizationId") UUID organizationId, @Param("from") Instant from);

    @Query("""
            select q.checkedInBy, count(q) from QueueEntry q where q.organization.id = :organizationId
              and q.checkedInAt >= :from group by q.checkedInBy
            """)
    List<Object[]> checkInsByStaffSince(@Param("organizationId") UUID organizationId, @Param("from") Instant from);

    @Query("""
            select p.startedByAccountId, count(p), coalesce(sum(p.amountSantim), 0) from Payment p
            where p.gateway = 'counter' and p.status = com.MyChart.models.PaymentStatus.SUCCEEDED and p.completedAt >= :from
              and p.bill.facility.organization.id = :organizationId
            group by p.startedByAccountId
            """)
    List<Object[]> counterPaymentsByStaffSince(@Param("organizationId") UUID organizationId, @Param("from") Instant from);

    @Query("""
            select p.method, coalesce(sum(p.amountSantim), 0) from Payment p
            where p.status = com.MyChart.models.PaymentStatus.SUCCEEDED and p.completedAt >= :from and p.completedAt < :to
              and p.bill.facility.organization.id = :organizationId
            group by p.method
            """)
    List<Object[]> paidByMethod(@Param("organizationId") UUID organizationId, @Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select count(b), coalesce(sum(b.amountSantim), 0) from Bill b
            where b.status = com.MyChart.models.BillStatus.DUE and b.facility.organization.id = :organizationId
            """)
    List<Object[]> outstanding(@Param("organizationId") UUID organizationId);

    @Query("""
            select coalesce(sum(b.amountSantim), 0) from Bill b where b.status = com.MyChart.models.BillStatus.DUE
              and b.facility.organization.id = :organizationId and b.patient.id = :patientId
            """)
    long outstandingFor(@Param("organizationId") UUID organizationId, @Param("patientId") UUID patientId);

    @Query("select count(r) from PatientRegistration r where r.organization.id = :organizationId and r.registeredAt >= :from")
    long registeredSince(@Param("organizationId") UUID organizationId, @Param("from") Instant from);

    @Query("""
            select count(q), max(q.checkedInAt) from QueueEntry q where q.organization.id = :organizationId and q.patient.id = :patientId
              and q.status <> com.MyChart.queue.QueueStatus.LEFT
            """)
    List<Object[]> visitsOf(@Param("organizationId") UUID organizationId, @Param("patientId") UUID patientId);

    @Query("""
            select e.actorAccountId, max(e.occurredAt) from AccessEvent e where e.action = com.MyChart.models.AccessAction.SIGN_IN
              and e.outcome = com.MyChart.models.AccessOutcome.ALLOWED and e.actorAccountId in :accounts group by e.actorAccountId
            """)
    List<Object[]> lastSignIns(@Param("accounts") Collection<UUID> accounts);

    @Query("""
            select e from AccessEvent e where e.actorAccountId = :account and e.action in :actions order by e.occurredAt desc
            """)
    List<AccessEvent> activity(@Param("account") UUID account, @Param("actions") Collection<com.MyChart.models.AccessAction> actions,
                               Pageable page);

    /** Payments completed at this organization's facilities in a period, newest first: counter, online and refunded. */
    @Query("""
            select p from Payment p join fetch p.bill b join fetch b.patient join fetch b.facility
            where p.completedAt >= :from and p.completedAt < :to and b.facility.organization.id = :organizationId
              and p.status in (com.MyChart.models.PaymentStatus.SUCCEEDED, com.MyChart.models.PaymentStatus.REFUNDED)
            order by p.completedAt desc
            """)
    List<com.MyChart.models.Payment> paymentsBetween(@Param("organizationId") UUID organizationId, @Param("from") Instant from,
                                                     @Param("to") Instant to);

    /** One cashier's cash taken at the counter in a period: [count, sum]. */
    @Query("""
            select count(p), coalesce(sum(p.amountSantim), 0) from Payment p
            where p.gateway = 'counter' and p.method = com.MyChart.models.PaymentMethod.CASH
              and p.status = com.MyChart.models.PaymentStatus.SUCCEEDED and p.startedByAccountId = :account
              and p.completedAt >= :from and p.completedAt < :to and p.bill.facility.organization.id = :organizationId
            """)
    List<Object[]> cashTakenBy(@Param("organizationId") UUID organizationId, @Param("account") UUID account,
                               @Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select q from QueueEntry q where q.organization.id = :organizationId and q.queueDate between :from and :to
            """)
    List<QueueEntry> queueBetween(@Param("organizationId") UUID organizationId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("""
            select r.registeredAt from PatientRegistration r where r.organization.id = :organizationId
              and r.registeredAt >= :from and r.registeredAt < :to
            """)
    List<Instant> registrationsBetween(@Param("organizationId") UUID organizationId, @Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select b.createdAt, b.amountSantim from Bill b where b.facility.organization.id = :organizationId
              and b.createdAt >= :from and b.createdAt < :to and b.status <> com.MyChart.models.BillStatus.VOID
            """)
    List<Object[]> billsIssuedBetween(@Param("organizationId") UUID organizationId, @Param("from") Instant from, @Param("to") Instant to);
}
