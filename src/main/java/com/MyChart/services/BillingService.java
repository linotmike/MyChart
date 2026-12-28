package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.dto.BillingDtos.BillResponse;
import com.MyChart.dto.BillingDtos.CreateBillRequest;
import com.MyChart.dto.BillingDtos.PaymentStarted;
import com.MyChart.dto.BillingDtos.PaymentState;
import com.MyChart.dto.BillingDtos.StartPaymentRequest;
import com.MyChart.dto.BillingDtos.VoidBillRequest;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.exceptions.ServiceUnavailableException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Bill;
import com.MyChart.models.BillStatus;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.Patient;
import com.MyChart.models.Payment;
import com.MyChart.models.PaymentEvent;
import com.MyChart.models.PaymentMethod;
import com.MyChart.models.PaymentStatus;
import com.MyChart.payments.PaymentGateway;
import com.MyChart.payments.PaymentGateway.CheckoutRequest;
import com.MyChart.payments.PaymentGateway.GatewayException;
import com.MyChart.payments.PaymentGateway.Outcome;
import com.MyChart.payments.PaymentGateway.Verification;
import com.MyChart.repositories.BillRepository;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.PaymentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.MyChart.dto.BillingDtos.etb;

/**
 * Bills and payments.
 *
 * <p>A bill is paid only when the payment gateway itself confirms a payment for exactly the bill's amount and
 * currency. Redirects and webhooks just prompt that check. Each confirmed payment gets the next receipt
 * number.
 */
@Service
@Transactional
public class BillingService {
    private static final Logger logger = LoggerFactory.getLogger(BillingService.class);
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] REF_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private final BillRepository bills;
    private final PaymentRepository payments;
    private final PatientRepository patients;
    private final FacilityRepository facilities;
    private final ClinicalAccess access;
    private final PaymentGateway gateway;
    private final Notifier notifier;
    private final String frontendUrl;
    private final com.MyChart.repositories.PaymentEventRepository events;
    private final java.time.Duration checkoutValidity;
    private final BillingAccess billingAccess;

    public BillingService(BillRepository bills, PaymentRepository payments, PatientRepository patients,
                          FacilityRepository facilities, ClinicalAccess access, PaymentGateway gateway, Notifier notifier,
                          @Value("${mychart.frontend-url}") String frontendUrl,
                          com.MyChart.repositories.PaymentEventRepository events,
                          @Value("${mychart.payments.checkout-valid-minutes:30}") long checkoutValidMinutes,
                          BillingAccess billingAccess) {
        this.billingAccess = billingAccess;
        this.events = events;
        this.checkoutValidity = java.time.Duration.ofMinutes(checkoutValidMinutes);
        this.bills = bills;
        this.payments = payments;
        this.patients = patients;
        this.facilities = facilities;
        this.access = access;
        this.gateway = gateway;
        this.notifier = notifier;
        this.frontendUrl = frontendUrl;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId) or @clinicalAccess.isFrontDeskFor(#patientId)")
    @Audited(value = AccessAction.BILL_LIST, patient = "#patientId")
    public List<BillResponse> list(UUID patientId) {
        boolean patient = access.isPatientSelf(patientId);
        return bills.findByPatient_IdOrderByServiceDateDescCreatedAtDesc(patientId).stream()
                .filter(bill -> patient || billingAccess.canManage(bill)).map(this::response).toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canBill(#patientId)")
    public List<com.MyChart.dto.FacilityResponse> billingFacilities(UUID patientId) {
        return facilities.billableFor(access.currentAccount().getId()).stream()
                .filter(facility -> facility.getCapabilities().billing() == com.MyChart.models.WorkflowAuthority.NATIVE)
                .map(com.MyChart.dto.FacilityResponse::from).toList();
    }

    @PreAuthorize("@clinicalAccess.canBill(#patientId)")
    @Audited(value = AccessAction.BILL_CREATE, patient = "#patientId", resource = "#result?.id()")
    public BillResponse create(UUID patientId, CreateBillRequest request) {
        // Dates are Addis Ababa calendar dates. The server clock runs in UTC, three hours behind.
        if (request.serviceDate().isAfter(java.time.LocalDate.now(ADDIS))) throw new BadRequestException("The service date cannot be in the future");
        if (request.dueDate().isBefore(request.serviceDate())) throw new BadRequestException("The due date cannot be before the service date");
        var facility = request.facilityId() == null ? null : facilities.findById(request.facilityId())
                .filter(found -> found.getStatus() == FacilityStatus.ACTIVE)
                .orElseThrow(() -> new BadRequestException("Choose an active facility"));
        Account issuer = access.currentAccount();
        if (facility != null && !billingAccess.canIssueAt(facility)) {
            throw new AccessDeniedException("Billing membership in this institution is required");
        }
        requireNativeBilling(facility);
        String issuerName = issuer.getRole() == AccountRole.PROVIDER ? access.currentProvider().getDisplayName() : issuer.getEmail();
        long santim = request.amountEtb().movePointRight(2).longValueExact();
        Bill bill = bills.save(new Bill(patient(patientId), facility, issuer.getId(), issuerName,
                request.description().trim(), request.serviceDate(), request.dueDate(), santim));
        notifier.patient(bill.getPatient(), "You have a new bill", "A new bill is ready.", "billing");
        return response(bill);
    }

    @PreAuthorize("@clinicalAccess.canBill(#patientId)")
    @Audited(value = AccessAction.BILL_VOID, patient = "#patientId", resource = "#billId")
    public BillResponse voidBill(UUID patientId, UUID billId, VoidBillRequest request) {
        bills.findByIdAndPatient_Id(billId, patientId).orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
        Bill bill = bills.lock(billId).orElseThrow();
        billingAccess.requireManage(bill);
        if (bill.getStatus() != BillStatus.DUE) throw new ConflictException("Only an unpaid bill can be voided");
        if (payments.findFirstByBill_IdAndStatusOrderByCreatedAtDesc(billId, PaymentStatus.PENDING).isPresent()) {
            throw new ConflictException("The patient has started paying this bill. Try again once the payment is settled.");
        }
        bill.voidBill(request.reason().trim());
        return response(bill);
    }

    /** The patient starts paying. Returns where to send them: the provider's checkout page, or the test checkout. */
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    @Audited(value = AccessAction.PAYMENT_START, patient = "#patientId", resource = "#billId")
    public PaymentStarted startPayment(UUID patientId, UUID billId, StartPaymentRequest request) {
        bills.findByIdAndPatient_Id(billId, patientId).orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
        // The bill row is locked, so two "Pay" presses for one bill are handled one after the other.
        Bill bill = bills.lock(billId).orElseThrow();
        if (bill.getStatus() != BillStatus.DUE) throw new ConflictException("This bill is not open for payment");
        requireNativeBilling(bill.getFacility());
        Account account = access.currentAccount();
        Instant now = Instant.now();

        // A checkout already open for this bill is reused rather than starting a second one, which could be paid too.
        var open = payments.findFirstByBill_IdAndStatusOrderByCreatedAtDesc(billId, PaymentStatus.PENDING);
        if (open.isPresent()) {
            Payment existing = payments.lockByTxRef(open.get().getTxRef()).orElseThrow();
            verify(existing, now);
            if (existing.getStatus() == PaymentStatus.PENDING) {
                if (existing.getCheckoutUrl() != null && existing.getCreatedAt().isAfter(now.minus(checkoutValidity))) {
                    record(existing, PaymentEvent.Kind.REUSED, null, account.getId(), now);
                    return new PaymentStarted(existing.getTxRef(), existing.getCheckoutUrl(), existing.isCheckoutSandbox());
                }
                existing.expire(now);
                // Written now, before the new payment: the database allows only one pending payment per bill.
                payments.saveAndFlush(existing);
                record(existing, PaymentEvent.Kind.EXPIRED, "Replaced by a new checkout", account.getId(), now);
            }
            if (bills.lock(billId).orElseThrow().getStatus() != BillStatus.DUE) {
                throw new ConflictException("This bill was just paid. Refresh to see the receipt.");
            }
        }

        Payment payment = payments.saveAndFlush(new Payment(bill, newTxRef(), gateway.name(),
                request == null || request.method() == null ? PaymentMethod.OTHER : request.method(), account.getId()));
        Patient patient = bill.getPatient();
        try {
            var checkout = gateway.start(new CheckoutRequest(payment.getTxRef(), etb(bill.getAmountSantim()),
                    bill.getCurrency(), account.getEmail(), patient.getGivenName(), patient.getFamilyName(),
                    patient.getPhoneNumber(), frontendUrl + "#billing"));
            payment.checkout(checkout.checkoutUrl(), checkout.sandbox());
            record(payment, PaymentEvent.Kind.STARTED, "ETB " + etb(payment.getAmountSantim()).toPlainString(), account.getId(), now);
            return new PaymentStarted(payment.getTxRef(), checkout.checkoutUrl(), checkout.sandbox());
        } catch (GatewayException failure) {
            logger.warn("Payment {} could not start: {}", payment.getTxRef(), failure.getMessage());
            throw new ServiceUnavailableException("Payments are not available right now. Please try again in a few minutes.");
        }
    }

    /** Asks the gateway about a payment and settles it. Safe to call any number of times. */
    @Audited(value = AccessAction.PAYMENT_CHECK, patient = "#result?.patientId()", resource = "#result?.bill()?.id()")
    public PaymentState check(String txRef) {
        Payment payment = payments.findByTxRef(txRef).orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
        UUID patientId = payment.getBill().getPatient().getId();
        if (!access.isPatientSelf(patientId)) billingAccess.requireManage(payment.getBill());
        return settle(txRef);
    }

    /** The tester's choice on the in-app test checkout. Only the paying patient can make it, and only in the sandbox. */
    public PaymentState completeSandbox(String txRef, boolean success) {
        if (!(gateway instanceof com.MyChart.payments.SandboxGateway sandbox)) throw new ResourceNotFoundException("Not found");
        Payment payment = payments.findByTxRef(txRef).orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
        if (!access.isPatientSelf(payment.getBill().getPatient().getId())) throw new AccessDeniedException("Access denied");
        sandbox.complete(txRef, success);
        return settle(txRef);
    }

    public boolean webhookAuthentic(byte[] body, String signature, String altSignature) {
        return gateway.webhookAuthentic(body, signature, altSignature);
    }

    /** Called for a gateway webhook that passed its signature check. */
    public void webhook(String txRef) {
        if (payments.findByTxRef(txRef).isEmpty()) {
            logger.info("Webhook for an unknown payment reference ignored");
            return;
        }
        settle(txRef);
    }

    private PaymentState settle(String txRef) {
        Payment payment = payments.lockByTxRef(txRef).orElseThrow();
        verify(payment, Instant.now());
        return state(payment);
    }

    /**
     * For the scheduled check: asks the gateway about one payment in its own transaction, so one failure does not
     * stop the others.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void reconcile(String txRef) {
        payments.lockByTxRef(txRef).ifPresent(payment -> verify(payment, Instant.now()));
    }

    /** Payments the scheduled check should ask the gateway about now. */
    @Transactional(readOnly = true)
    public List<String> dueForCheck(int limit) {
        Instant now = Instant.now();
        return payments.dueForCheck(now.minus(java.time.Duration.ofMinutes(2)), now.minus(java.time.Duration.ofDays(7)),
                now.minus(java.time.Duration.ofMinutes(5)), org.springframework.data.domain.PageRequest.of(0, limit));
    }

    /** Asks the gateway about a pending or replaced checkout and applies the answer. Other payments are final. */
    private void verify(Payment payment, Instant now) {
        if (payment.getStatus() != PaymentStatus.PENDING && payment.getStatus() != PaymentStatus.EXPIRED) return;
        payment.checked(now);
        Verification result;
        try {
            result = gateway.verify(payment.getTxRef());
        } catch (GatewayException failure) {
            logger.warn("Payment {} could not be checked: {}", payment.getTxRef(), failure.getMessage());
            return;
        }
        apply(payment, result);
    }

    private void apply(Payment payment, Verification result) {
        Instant now = Instant.now();
        if (result.outcome() == Outcome.PENDING) return;
        if (result.outcome() == Outcome.FAILED) {
            if (payment.getStatus() == PaymentStatus.PENDING) {
                payment.fail("The payment was not completed", now);
                record(payment, PaymentEvent.Kind.FAILED, null, null, now);
            }
            return;
        }
        BigDecimal expected = etb(payment.getAmountSantim());
        boolean matches = result.amount() != null && result.amount().compareTo(expected) == 0
                && payment.getCurrency().equalsIgnoreCase(result.currency() == null ? "" : result.currency())
                && payment.getTxRef().equals(result.txRef());
        if (!matches) {
            logger.error("Payment {} was confirmed by the gateway with a different amount, currency or reference. Not applied.", payment.getTxRef());
            payment.fail("The payment did not match the bill. Contact the clinic.", now);
            String detail = "Gateway confirmed " + (result.amount() == null ? "no amount" : result.amount().toPlainString()) + " "
                    + result.currency() + " for " + result.txRef() + "; the bill is " + expected.toPlainString() + " " + payment.getCurrency();
            payment.flag("Gateway confirmed a different amount, currency or reference. Check with the payment provider; refund if money was taken.");
            record(payment, PaymentEvent.Kind.MISMATCH, detail, null, now);
            return;
        }
        payment.succeed(result.reference(), now);
        record(payment, PaymentEvent.Kind.SUCCEEDED, "Gateway reference " + result.reference(), null, now);
        Bill bill = bills.lock(payment.getBill().getId()).orElseThrow();
        if (bill.getStatus() != BillStatus.DUE) {
            logger.error("Payment {} succeeded for a bill that is already {}. It must be refunded.", payment.getTxRef(), bill.getStatus());
            String reason = bill.getStatus() == BillStatus.PAID
                    ? "Paid twice: this bill was already paid (receipt " + bill.getReceiptNumber() + "). Refund this payment."
                    : "Paid after the bill was voided. Refund this payment.";
            payment.flag(reason);
            record(payment, PaymentEvent.Kind.PAID_TWICE, reason, null, now);
            return;
        }
        markPaid(bill, expected, now);
    }

    /** Gives the bill the next receipt number and tells the patient. */
    private String markPaid(Bill bill, BigDecimal amount, Instant now) {
        String receipt = String.format(Locale.ROOT, "MC-%d-%06d", Year.now(ADDIS).getValue(), bills.nextReceiptNumber());
        bill.markPaid(receipt, now);
        notifier.patient(bill.getPatient(), "Payment received - receipt " + receipt,
                "We received your payment of ETB " + amount.toPlainString() + ". Your receipt number is " + receipt + ".",
                "billing");
        return receipt;
    }

    public record CounterPaymentRequest(@jakarta.validation.constraints.NotNull PaymentMethod method,
                                        @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.DecimalMin("0.01")
                                        @jakarta.validation.constraints.Digits(integer = 7, fraction = 2) BigDecimal amountEtb,
                                        @jakarta.validation.constraints.Size(max = 100) String reference) {}

    public record CounterPaymentResponse(String txRef, String receipt, BigDecimal amountEtb, PaymentMethod method,
                                         String reference, Instant receivedAt, String receivedBy, BillResponse bill) {}

    /**
     * Front desk staff record a cash or card payment taken at the counter. The whole amount is paid at once, and a bill
     * that the patient has started paying online is left until that payment is settled, so it cannot be paid twice.
     */
    @PreAuthorize("@clinicalAccess.canBill(#patientId)")
    @Audited(value = AccessAction.COUNTER_PAYMENT_RECORD, patient = "#patientId", resource = "#billId")
    public CounterPaymentResponse recordCounterPayment(UUID patientId, UUID billId, CounterPaymentRequest request) {
        if (request.method() != PaymentMethod.CASH && request.method() != PaymentMethod.CARD) {
            throw new BadRequestException("Choose cash or card for a payment taken at the counter");
        }
        bills.findByIdAndPatient_Id(billId, patientId).orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
        Bill bill = bills.lock(billId).orElseThrow();
        billingAccess.requireManage(bill);
        if (bill.getStatus() != BillStatus.DUE) {
            throw new ConflictException(bill.getStatus() == BillStatus.PAID
                    ? "This bill is already paid (receipt " + bill.getReceiptNumber() + ")." : "This bill was voided.");
        }
        BigDecimal due = etb(bill.getAmountSantim());
        if (request.amountEtb().compareTo(due) != 0) {
            throw new BadRequestException("Enter the full amount due, ETB " + due.toPlainString() + ". Part payments are not supported yet.");
        }
        return takeAtCounter(bill, request.method(), request.reference(), access.currentAccount());
    }

    /**
     * Records the full amount of a due bill as taken at a counter. Callers authorize first: the front desk through
     * recordCounterPayment, a pharmacy through PharmacyService. The bill must be locked by the caller's transaction.
     */
    public CounterPaymentResponse takeAtCounter(Bill bill, PaymentMethod method, String rawReference, Account cashier) {
        if (method != PaymentMethod.CASH && method != PaymentMethod.CARD) {
            throw new BadRequestException("Choose cash or card for a payment taken at the counter");
        }
        if (bill.getStatus() != BillStatus.DUE) {
            throw new ConflictException(bill.getStatus() == BillStatus.PAID
                    ? "This bill is already paid (receipt " + bill.getReceiptNumber() + ")." : "This bill was voided.");
        }
        UUID billId = bill.getId();
        BigDecimal due = etb(bill.getAmountSantim());
        Instant now = Instant.now();
        requireNoOnlinePayment(billId, now);
        String reference = rawReference == null || rawReference.isBlank() ? null : rawReference.trim();
        Payment payment = payments.saveAndFlush(new Payment(bill, newTxRef(), "counter", method, cashier.getId()));
        payment.succeed(reference, now);
        record(payment, PaymentEvent.Kind.RECEIVED_AT_COUNTER,
                (method == PaymentMethod.CASH ? "Cash" : "Card") + " taken at the counter" + (reference == null ? "" : ", reference " + reference),
                cashier.getId(), now);
        String receipt = markPaid(bill, due, now);
        return new CounterPaymentResponse(payment.getTxRef(), receipt, due, method, reference, now,
                cashier.getEmail(), response(bill));
    }

    /** Refuses while the patient is paying the bill online, after checking that payment with the gateway. */
    private void requireNoOnlinePayment(UUID billId, Instant now) {
        var open = payments.findFirstByBill_IdAndStatusOrderByCreatedAtDesc(billId, PaymentStatus.PENDING);
        if (open.isEmpty()) return;
        Payment pending = payments.lockByTxRef(open.get().getTxRef()).orElseThrow();
        verify(pending, now);
        if (pending.getStatus() == PaymentStatus.PENDING) {
            throw new ConflictException("The patient has started paying this bill online. Ask them to finish or cancel it, then try again.");
        }
        if (bills.lock(billId).orElseThrow().getStatus() != BillStatus.DUE) {
            throw new ConflictException("This bill was just paid online. Refresh to see the receipt.");
        }
    }

    /**
     * A bill from a pharmacy for an accepted prescription, which the patient may pay online. Null where the pharmacy
     * does not bill in MyChart: then the patient pays at the pharmacy. Callers authorize first.
     */
    public Bill issuePharmacyBill(com.MyChart.models.Patient patient, com.MyChart.models.Facility pharmacy, Account issuer,
                                  String description, long santim) {
        if (santim <= 0 || !pharmacy.isOperational()
                || pharmacy.getCapabilities().billing() != com.MyChart.models.WorkflowAuthority.NATIVE) {
            return null;
        }
        LocalDate today = LocalDate.now(ADDIS);
        Bill bill = bills.save(new Bill(patient, pharmacy, issuer.getId(), pharmacy.getName(), description, today, today.plusDays(14), santim));
        return bill;
    }

    /** Voids a pharmacy bill that is still due, once nobody is paying it online. Callers authorize first. */
    public void voidPharmacyBill(UUID billId, String reason) {
        Bill bill = bills.lock(billId).orElseThrow();
        if (bill.getStatus() != BillStatus.DUE) return;
        requireNoOnlinePayment(billId, Instant.now());
        bills.lock(billId).orElseThrow().voidBill(reason);
    }

    /** Locks a bill in the caller's transaction, for takeAtCounter. */
    public Bill lockBill(UUID billId) {
        return bills.lock(billId).orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
    }

    public BillStatus statusOf(UUID billId) {
        return bills.findById(billId).map(Bill::getStatus).orElse(null);
    }

    public String receiptOf(UUID billId) {
        return bills.findById(billId).map(Bill::getReceiptNumber).orElse(null);
    }

    /** Every payment on a patient's bills, newest first, with its history: for the clinic's billing staff. */
    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canBill(#patientId)")
    @Audited(value = AccessAction.PAYMENT_LIST, patient = "#patientId")
    public List<com.MyChart.dto.BillingDtos.PaymentRecord> paymentsFor(UUID patientId) {
        return payments.findByBill_Patient_IdOrderByCreatedAtDesc(patientId).stream()
                .filter(payment -> billingAccess.canManage(payment.getBill()))
                .map(payment -> com.MyChart.dto.BillingDtos.PaymentRecord.from(payment,
                        events.findByPaymentIdOrderByOccurredAtAsc(payment.getId())))
                .toList();
    }

    /**
     * Billing staff record a refund made in the payment provider's dashboard, for a payment flagged for review.
     * MyChart does not move money itself.
     */
    @PreAuthorize("@clinicalAccess.canBill(#patientId)")
    @Audited(value = AccessAction.PAYMENT_REFUND, patient = "#patientId")
    public com.MyChart.dto.BillingDtos.PaymentRecord recordRefund(UUID patientId, String txRef, String reference, String note) {
        Payment payment = payments.lockByTxRef(txRef)
                .filter(found -> found.getBill().getPatient().getId().equals(patientId))
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
        billingAccess.requireManage(payment.getBill());
        if (!payment.isNeedsReview()) {
            throw new BadRequestException("Only payments flagged for review are refunded here. Void or adjust the bill instead.");
        }
        if (reference == null || reference.isBlank()) throw new BadRequestException("Enter the refund reference from the payment provider");
        Instant now = Instant.now();
        UUID actor = access.currentAccount().getId();
        payment.refund(reference.trim(), actor, now);
        record(payment, PaymentEvent.Kind.REFUNDED, "Refund " + reference.trim() + (note == null || note.isBlank() ? "" : ": " + note.trim()), actor, now);
        notifier.patient(payment.getBill().getPatient(), "Refund recorded",
                "A refund of ETB " + etb(payment.getAmountSantim()).toPlainString() + " was recorded for you.", "billing");
        return com.MyChart.dto.BillingDtos.PaymentRecord.from(payment, events.findByPaymentIdOrderByOccurredAtAsc(payment.getId()));
    }

    private void record(Payment payment, PaymentEvent.Kind kind, String detail, UUID actor, Instant at) {
        events.save(new PaymentEvent(payment.getId(), kind, detail, actor, at));
    }

    private static void requireNativeBilling(com.MyChart.models.Facility facility) {
        if (facility != null && (!facility.isOperational()
                || facility.getCapabilities().billing() != com.MyChart.models.WorkflowAuthority.NATIVE)) {
            throw new BadRequestException("New billing and checkout are disabled at this institution");
        }
    }

    private PaymentState state(Payment payment) {
        return new PaymentState(payment.getTxRef(), payment.getStatus(), payment.getFailureReason(),
                payment.getBill().getPatient().getId(), response(payment.getBill()));
    }

    private BillResponse response(Bill bill) {
        String pending = bill.getStatus() == BillStatus.DUE
                ? payments.findFirstByBill_IdAndStatusOrderByCreatedAtDesc(bill.getId(), PaymentStatus.PENDING).map(Payment::getTxRef).orElse(null)
                : null;
        return BillResponse.from(bill, pending, billingAccess.canManage(bill));
    }

    private Patient patient(UUID id) {
        return patients.findById(id).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    /** "MC-" and 20 unambiguous letters and digits: unguessable, and safe in any gateway's reference field. */
    static String newTxRef() {
        StringBuilder ref = new StringBuilder("MC-");
        for (int i = 0; i < 20; i++) ref.append(REF_CHARS[RANDOM.nextInt(REF_CHARS.length)]);
        return ref.toString();
    }
}
