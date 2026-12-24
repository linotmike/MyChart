package com.MyChart.dto;

import com.MyChart.models.Bill;
import com.MyChart.models.BillStatus;
import com.MyChart.models.PaymentMethod;
import com.MyChart.models.PaymentStatus;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class BillingDtos {
    private BillingDtos() {}

    public record CreateBillRequest(@NotBlank @Size(max = 200) String description,
                                    @NotNull LocalDate serviceDate,
                                    @NotNull LocalDate dueDate,
                                    @NotNull @DecimalMin("1.00") @DecimalMax("1000000.00") @Digits(integer = 7, fraction = 2) BigDecimal amountEtb,
                                    UUID facilityId) {
    }

    public record VoidBillRequest(@NotBlank @Size(max = 200) String reason) {
    }

    public record StartPaymentRequest(PaymentMethod method) {
    }

    public record SandboxOutcome(boolean success) {
    }

    public record BillResponse(UUID id, String description, String facility, LocalDate serviceDate, BigDecimal amountEtb,
                               String currency, BillStatus status, LocalDate dueDate, String receipt, Instant paidAt,
                               String voidReason, String pendingTxRef, boolean canManage, boolean paymentAllowed) {
        public static BillResponse from(Bill bill, String pendingTxRef) {
            return from(bill, pendingTxRef, false);
        }

        public static BillResponse from(Bill bill, String pendingTxRef, boolean canManage) {
            return new BillResponse(bill.getId(), bill.getDescription(),
                    bill.getFacility() == null ? bill.getIssuerName() : bill.getFacility().getName(), bill.getServiceDate(),
                    etb(bill.getAmountSantim()), bill.getCurrency(), bill.getStatus(), bill.getDueDate(),
                    bill.getReceiptNumber(), bill.getPaidAt(), bill.getVoidReason(), pendingTxRef, canManage,
                    bill.getFacility() == null || bill.getFacility().isOperational()
                            && bill.getFacility().getCapabilities().billing() == com.MyChart.models.WorkflowAuthority.NATIVE);
        }
    }

    /** {@code sandbox} means: show the in-app test checkout instead of leaving for the provider's page. */
    public record PaymentStarted(String txRef, String checkoutUrl, boolean sandbox) {
    }

    public record PaymentState(String txRef, PaymentStatus status, String failureReason, UUID patientId, BillResponse bill) {
    }

    public static BigDecimal etb(long santim) {
        return BigDecimal.valueOf(santim, 2);
    }

    public record PaymentEventRecord(com.MyChart.models.PaymentEvent.Kind event, String detail, Instant at) {}

    /** A payment as billing staff see it: what happened, and whether someone must look at it. */
    public record PaymentRecord(String txRef, UUID billId, String billDescription, BigDecimal amountEtb, String currency,
                                com.MyChart.models.PaymentMethod method, com.MyChart.models.PaymentStatus status,
                                Instant createdAt, Instant completedAt, boolean needsReview, String reviewReason,
                                String refundReference, Instant refundedAt, java.util.List<PaymentEventRecord> events) {
        public static PaymentRecord from(com.MyChart.models.Payment payment, java.util.List<com.MyChart.models.PaymentEvent> events) {
            return new PaymentRecord(payment.getTxRef(), payment.getBill().getId(), payment.getBill().getDescription(),
                    etb(payment.getAmountSantim()), payment.getCurrency(), payment.getMethod(), payment.getStatus(),
                    payment.getCreatedAt(), payment.getCompletedAt(), payment.isNeedsReview(), payment.getReviewReason(),
                    payment.getRefundReference(), payment.getRefundedAt(),
                    events.stream().map(e -> new PaymentEventRecord(e.getEvent(), e.getDetail(), e.getOccurredAt())).toList());
        }
    }

    public record RefundRequest(@NotBlank @Size(max = 100) String reference, @Size(max = 200) String note) {}
}
