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

    public BillingService(BillRepository bills, PaymentRepository payments, PatientRepository patients,
                          FacilityRepository facilities, ClinicalAccess access, PaymentGateway gateway, Notifier notifier,
                          @Value("${mychart.frontend-url}") String frontendUrl) {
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
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.BILL_LIST, patient = "#patientId")
    public List<BillResponse> list(UUID patientId) {
        return bills.findByPatient_IdOrderByServiceDateDescCreatedAtDesc(patientId).stream().map(this::response).toList();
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
        String issuerName = issuer.getRole() == AccountRole.PROVIDER ? access.currentProvider().getDisplayName() : issuer.getEmail();
        long santim = request.amountEtb().movePointRight(2).longValueExact();
        Bill bill = bills.save(new Bill(patient(patientId), facility, issuer.getId(), issuerName,
                request.description().trim(), request.serviceDate(), request.dueDate(), santim));
        var account = bill.getPatient().getAccount();
        notifier.afterCommit(account == null ? null : account.getEmail(), "You have a new bill",
                "A new bill is ready in MyChart Ethiopia.", "billing");
        return BillResponse.from(bill, null);
    }

    @PreAuthorize("@clinicalAccess.canBill(#patientId)")
    @Audited(value = AccessAction.BILL_VOID, patient = "#patientId", resource = "#billId")
    public BillResponse voidBill(UUID patientId, UUID billId, VoidBillRequest request) {
        bills.findByIdAndPatient_Id(billId, patientId).orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
        Bill bill = bills.lock(billId).orElseThrow();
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
        Bill bill = bills.lock(billId).orElseThrow();
        if (bill.getStatus() != BillStatus.DUE) throw new ConflictException("This bill is not open for payment");
        Account account = access.currentAccount();
        Payment payment = payments.save(new Payment(bill, newTxRef(), gateway.name(),
                request == null || request.method() == null ? PaymentMethod.OTHER : request.method(), account.getId()));
        Patient patient = bill.getPatient();
        try {
            var checkout = gateway.start(new CheckoutRequest(payment.getTxRef(), etb(bill.getAmountSantim()),
                    bill.getCurrency(), account.getEmail(), patient.getGivenName(), patient.getFamilyName(),
                    patient.getPhoneNumber(), frontendUrl + "#billing"));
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
        if (!access.isPatientSelf(patientId) && !access.canBill(patientId)) throw new AccessDeniedException("Access denied");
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
        if (payment.getStatus() == PaymentStatus.PENDING) {
            Verification result;
            try {
                result = gateway.verify(txRef);
            } catch (GatewayException failure) {
                logger.warn("Payment {} could not be checked: {}", txRef, failure.getMessage());
                return state(payment);
            }
            apply(payment, result);
        }
        return state(payment);
    }

    private void apply(Payment payment, Verification result) {
        Instant now = Instant.now();
        if (result.outcome() == Outcome.PENDING) return;
        if (result.outcome() == Outcome.FAILED) {
            payment.fail("The payment was not completed", now);
            return;
        }
        BigDecimal expected = etb(payment.getAmountSantim());
        boolean matches = result.amount() != null && result.amount().compareTo(expected) == 0
                && payment.getCurrency().equalsIgnoreCase(result.currency() == null ? "" : result.currency())
                && payment.getTxRef().equals(result.txRef());
        if (!matches) {
            logger.error("Payment {} was confirmed by the gateway with a different amount, currency or reference. Not applied.", payment.getTxRef());
            payment.fail("The payment did not match the bill. Contact the clinic.", now);
            return;
        }
        payment.succeed(result.reference(), now);
        Bill bill = bills.lock(payment.getBill().getId()).orElseThrow();
        if (bill.getStatus() != BillStatus.DUE) {
            logger.error("Payment {} succeeded for a bill that is already {}. It must be refunded.", payment.getTxRef(), bill.getStatus());
            return;
        }
        String receipt = String.format(Locale.ROOT, "MC-%d-%06d", Year.now(ADDIS).getValue(), bills.nextReceiptNumber());
        bill.markPaid(receipt, now);
        var account = bill.getPatient().getAccount();
        notifier.afterCommit(account == null ? null : account.getEmail(), "Payment received - receipt " + receipt,
                "We received your payment of ETB " + expected.toPlainString() + ". Your receipt number is " + receipt + ".",
                "billing");
    }

    private PaymentState state(Payment payment) {
        return new PaymentState(payment.getTxRef(), payment.getStatus(), payment.getFailureReason(),
                payment.getBill().getPatient().getId(), response(payment.getBill()));
    }

    private BillResponse response(Bill bill) {
        String pending = bill.getStatus() == BillStatus.DUE
                ? payments.findFirstByBill_IdAndStatusOrderByCreatedAtDesc(bill.getId(), PaymentStatus.PENDING).map(Payment::getTxRef).orElse(null)
                : null;
        return BillResponse.from(bill, pending);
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
