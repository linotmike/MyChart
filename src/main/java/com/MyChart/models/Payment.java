package com.MyChart.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** One attempt to pay a bill through a payment gateway, identified to the gateway by {@link #getTxRef()}. */
@Entity
@Table(name = "payments")
public class Payment {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bill_id", nullable = false, updatable = false)
    private Bill bill;
    @Column(name = "tx_ref", nullable = false, length = 40, updatable = false)
    private String txRef;
    @Column(nullable = false, length = 20, updatable = false)
    private String gateway;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private PaymentMethod method;
    @Column(name = "amount_santim", nullable = false, updatable = false)
    private long amountSantim;
    @Column(nullable = false, length = 3, updatable = false)
    private String currency;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status = PaymentStatus.PENDING;
    @Column(name = "gateway_reference", length = 100)
    private String gatewayReference;
    @Column(name = "failure_reason", length = 200)
    private String failureReason;
    @Column(name = "started_by_account_id", nullable = false, updatable = false)
    private UUID startedByAccountId;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Column(name = "checkout_url", length = 500)
    private String checkoutUrl;
    @Column(name = "checkout_sandbox", nullable = false)
    private boolean checkoutSandbox;
    @Column(name = "last_checked_at")
    private Instant lastCheckedAt;
    @Column(name = "needs_review", nullable = false)
    private boolean needsReview;
    @Column(name = "review_reason", length = 300)
    private String reviewReason;
    @Column(name = "refund_reference", length = 100)
    private String refundReference;
    @Column(name = "refunded_at")
    private Instant refundedAt;
    @Column(name = "refunded_by_account_id")
    private UUID refundedByAccountId;

    protected Payment() {}

    public Payment(Bill bill, String txRef, String gateway, PaymentMethod method, UUID startedByAccountId) {
        this.bill = bill;
        this.txRef = txRef;
        this.gateway = gateway;
        this.method = method;
        this.amountSantim = bill.getAmountSantim();
        this.currency = bill.getCurrency();
        this.startedByAccountId = startedByAccountId;
        this.createdAt = Instant.now();
    }

    public void succeed(String gatewayReference, Instant at) {
        this.status = PaymentStatus.SUCCEEDED;
        this.gatewayReference = gatewayReference;
        this.completedAt = at;
    }

    public void fail(String reason, Instant at) {
        this.status = PaymentStatus.FAILED;
        this.failureReason = reason;
        this.completedAt = at;
    }

    public UUID getId() { return id; }
    public Bill getBill() { return bill; }
    public String getTxRef() { return txRef; }
    public String getGateway() { return gateway; }
    public PaymentMethod getMethod() { return method; }
    public long getAmountSantim() { return amountSantim; }
    public String getCurrency() { return currency; }
    public PaymentStatus getStatus() { return status; }
    public String getGatewayReference() { return gatewayReference; }
    public String getFailureReason() { return failureReason; }
    public UUID getStartedByAccountId() { return startedByAccountId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
    public String getCheckoutUrl() { return checkoutUrl; }
    public boolean isCheckoutSandbox() { return checkoutSandbox; }
    public Instant getLastCheckedAt() { return lastCheckedAt; }
    public boolean isNeedsReview() { return needsReview; }
    public String getReviewReason() { return reviewReason; }
    public String getRefundReference() { return refundReference; }
    public Instant getRefundedAt() { return refundedAt; }

    public void checkout(String url, boolean sandbox) {
        this.checkoutUrl = url;
        this.checkoutSandbox = sandbox;
    }

    public void checked(Instant at) { this.lastCheckedAt = at; }

    /** Replaced by a newer checkout. A late success is still recognized. */
    public void expire(Instant at) {
        this.status = PaymentStatus.EXPIRED;
        this.completedAt = at;
    }

    /** Money may have moved where it should not have: someone in billing must look. */
    public void flag(String reason) {
        this.needsReview = true;
        this.reviewReason = reason.length() > 300 ? reason.substring(0, 299) + "…" : reason;
    }

    public void refund(String reference, UUID accountId, Instant at) {
        this.status = PaymentStatus.REFUNDED;
        this.refundReference = reference;
        this.refundedByAccountId = accountId;
        this.refundedAt = at;
        this.needsReview = false;
    }
}
