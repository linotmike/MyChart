package com.MyChart.console;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A cashier's end-of-day cash count: what MyChart expected from their cash payments and what they counted. */
@Entity
@Table(name = "cash_closes")
public class CashClose {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;
    @Column(name = "close_date", nullable = false, updatable = false)
    private LocalDate closeDate;
    @Column(name = "expected_santim", nullable = false, updatable = false)
    private long expectedSantim;
    @Column(name = "counted_santim", nullable = false, updatable = false)
    private long countedSantim;
    @Column(name = "cash_payments", nullable = false, updatable = false)
    private int cashPayments;
    @Column(length = 300, updatable = false)
    private String note;
    @Column(name = "closed_at", nullable = false, updatable = false)
    private Instant closedAt;

    protected CashClose() {}

    public CashClose(UUID organizationId, UUID accountId, LocalDate closeDate, long expectedSantim, long countedSantim,
                     int cashPayments, String note) {
        this.organizationId = organizationId;
        this.accountId = accountId;
        this.closeDate = closeDate;
        this.expectedSantim = expectedSantim;
        this.countedSantim = countedSantim;
        this.cashPayments = cashPayments;
        this.note = note;
        this.closedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getAccountId() { return accountId; }
    public LocalDate getCloseDate() { return closeDate; }
    public long getExpectedSantim() { return expectedSantim; }
    public long getCountedSantim() { return countedSantim; }
    public int getCashPayments() { return cashPayments; }
    public String getNote() { return note; }
    public Instant getClosedAt() { return closedAt; }
}
