package com.MyChart.pharmacy;

import com.MyChart.audit.Audited;
import com.MyChart.dto.BillingDtos;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Account;
import com.MyChart.models.Facility;
import com.MyChart.models.Medication;
import com.MyChart.models.MedicationStatus;
import com.MyChart.models.Patient;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.MedicationRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.services.ClinicalAccess;
import com.MyChart.services.Notifier;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Electronic prescriptions sent to a pharmacy (EFDA prescription directive: a unique serial number, visible only to
 * authorized people, naming the prescriber). The patient or their care team sends an active medication to a licensed
 * pharmacy; the pharmacy accepts it with a price or declines it, marks it ready with a pickup code, and a pharmacist
 * dispenses it when the patient gives the code. A repeat after the first dispensing uses one of the prescriber's refills.
 */
@Service
@Transactional
public class PharmacyService {
    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    private static final SecureRandom RANDOM = new SecureRandom();
    /**
     * Narcotic and psychotropic medicines need EFDA's separate controlled-medicine process, which this first version
     * does not support. A safety net on the medication name, not a complete schedule: prescribers stay responsible.
     */
    private static final Set<String> CONTROLLED = Set.of("morphine", "pethidine", "meperidine", "fentanyl", "tramadol",
            "codeine", "oxycodone", "hydrocodone", "hydromorphone", "methadone", "buprenorphine", "tapentadol", "pentazocine",
            "ketamine", "diazepam", "lorazepam", "alprazolam", "clonazepam", "midazolam", "chlordiazepoxide", "bromazepam",
            "nitrazepam", "phenobarbital", "zolpidem", "methylphenidate", "amphetamine", "dexamfetamine", "dextroamphetamine",
            "cocaine", "pregabalin");

    private final PharmacyOrderRepository orders;
    private final MedicationRepository medications;
    private final PatientRepository patients;
    private final FacilityRepository facilities;
    private final ClinicalAccess access;
    private final Notifier notifier;
    private final com.MyChart.services.BillingService billing;

    public PharmacyService(PharmacyOrderRepository orders, MedicationRepository medications, PatientRepository patients,
                           FacilityRepository facilities, ClinicalAccess access, Notifier notifier,
                           com.MyChart.services.BillingService billing) {
        this.billing = billing;
        this.orders = orders;
        this.medications = medications;
        this.patients = patients;
        this.facilities = facilities;
        this.access = access;
        this.notifier = notifier;
    }

    public record Pharmacy(UUID id, String name, String city, String subCity, String addressLine, String phone) {}

    public record Order(UUID id, String serialNumber, String status, UUID medicationId, String medicationName, String dose,
                        String instructions, boolean refill, Pharmacy pharmacy, String prescriber, BigDecimal priceEtb,
                        String pharmacyNote, String pickupCode, Instant sentAt, Instant acceptedAt, Instant readyAt,
                        Instant closedAt, UUID patientId, String patientName, java.time.LocalDate patientDateOfBirth,
                        UUID billId, String payment, String receipt) {}

    public record PatientOrders(Pharmacy preferredPharmacy, List<Order> orders) {}

    public record SendRequest(UUID pharmacyId) {}
    public record PreferredRequest(UUID pharmacyId) {}
    public record AcceptRequest(@NotNull @DecimalMin("0.00") @DecimalMax("1000000.00") @Digits(integer = 7, fraction = 2) BigDecimal priceEtb,
                                @Size(max = 300) String note) {}
    public record DeclineRequest(@NotBlank @Size(max = 300) String reason) {}
    /** At hand-over: the pickup code, and how an unpaid prescription was paid at the counter. */
    public record DispenseRequest(@NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "Enter the 6-digit pickup code") String pickupCode,
                                  com.MyChart.models.PaymentMethod paidWith, @Size(max = 100) String reference) {}

    // --- Patients and their care team ---

    @Transactional(readOnly = true)
    public List<Pharmacy> directory(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT).replace("%", "").replace("_", "");
        if (q.length() > 80) throw new BadRequestException("Search for at most 80 characters");
        return orders.pharmacies(q.isEmpty() ? "" : "%" + q + "%").stream().limit(50).map(PharmacyService::pharmacy).toList();
    }

    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.PHARMACY_ORDER_LIST, patient = "#patientId")
    public PatientOrders forPatient(UUID patientId) {
        Patient patient = patients.findById(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        return new PatientOrders(patient.getPreferredPharmacy() == null ? null : pharmacy(patient.getPreferredPharmacy()),
                orders.findByPatient_IdOrderBySentAtDesc(patientId).stream().map(o -> view(o, true)).toList());
    }

    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.PREFERRED_PHARMACY_UPDATE, patient = "#patientId")
    public Pharmacy setPreferred(UUID patientId, UUID pharmacyId) {
        Patient patient = patients.findById(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        Facility chosen = pharmacyId == null ? null : licensed(pharmacyId);
        patient.setPreferredPharmacy(chosen);
        return chosen == null ? null : pharmacy(chosen);
    }

    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.PHARMACY_ORDER_SEND, patient = "#patientId", resource = "#medicationId")
    public Order send(UUID patientId, UUID medicationId, UUID pharmacyId) {
        Account sender = access.currentAccount();
        if (sender.getRole() == com.MyChart.models.AccountRole.PLATFORM_ADMIN) throw new org.springframework.security.access.AccessDeniedException("Not allowed");
        Medication medication = medications.findById(medicationId).filter(m -> m.getPatient().getId().equals(patientId))
                .orElseThrow(() -> new ResourceNotFoundException("Medication not found"));
        if (medication.getStatus() != MedicationStatus.ACTIVE) throw new ConflictException("Only an active medication can be sent to a pharmacy");
        if (medication.getPrescribedBy() == null) {
            throw new ConflictException("This medication has no MyChart prescriber, so it can't be sent as an electronic prescription");
        }
        if (controlled(medication.getName())) {
            throw new ConflictException("Controlled medicines (narcotics and psychotropics) can't be sent electronically yet. Use a paper prescription.");
        }
        Patient patient = medication.getPatient();
        UUID target = pharmacyId != null ? pharmacyId
                : patient.getPreferredPharmacy() != null ? patient.getPreferredPharmacy().getId() : null;
        if (target == null) throw new BadRequestException("Choose a pharmacy");
        Facility pharmacy = licensed(target);
        boolean refill = orders.existsByMedication_IdAndStatus(medicationId, PharmacyOrderStatus.DISPENSED);
        if (refill && medication.getRefillsLeft() <= 0) {
            throw new ConflictException("This medication was already dispensed and has no refills left. Request a refill from the doctor first.");
        }
        if (orders.existsByOpenMedicationId(medicationId)) {
            throw new ConflictException("This medication is already at a pharmacy. Cancel that order first to send it elsewhere.");
        }
        String serial = String.format(Locale.ROOT, "RX-%d-%06d", Year.now(ADDIS).getValue(), orders.nextSerial());
        PharmacyOrder order;
        try {
            order = orders.saveAndFlush(new PharmacyOrder(serial, medication, pharmacy, refill, sender.getId()));
        } catch (org.springframework.dao.DataIntegrityViolationException alreadyOpen) {
            throw new ConflictException("This medication is already at a pharmacy. Cancel that order first to send it elsewhere.");
        }
        notifier.patient(patient, "Prescription sent to " + pharmacy.getName(),
                medication.getName() + " was sent to " + pharmacy.getName() + " (" + serial + "). We'll tell you when they reply.", "medications");
        return view(order, true);
    }

    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.PHARMACY_ORDER_CANCEL, patient = "#patientId", resource = "#orderId")
    public Order cancel(UUID patientId, UUID orderId) {
        PharmacyOrder order = orders.lock(orderId).filter(o -> o.getPatient().getId().equals(patientId))
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
        if (!order.getStatus().open()) throw new ConflictException("This order is already closed");
        releaseBill(order, "The prescription was cancelled",
                "This prescription is already paid. Pick it up, or ask the pharmacy about a refund.");
        order.close(PharmacyOrderStatus.CANCELLED, null, access.currentAccount().getId(), Instant.now());
        return view(order, true);
    }

    // --- Pharmacy staff ---

    @Transactional(readOnly = true)
    public List<Pharmacy> workplaces() {
        Account account = access.currentAccount();
        return orders.workplaces(account.getId()).stream().distinct().map(PharmacyService::pharmacy).toList();
    }

    @PreAuthorize("@pharmacyAccess.worksAt(#pharmacyId)")
    @Audited(value = AccessAction.PHARMACY_QUEUE_VIEW, resource = "#pharmacyId")
    public List<Order> queue(UUID pharmacyId, boolean closed) {
        Set<PharmacyOrderStatus> statuses = closed
                ? EnumSet.of(PharmacyOrderStatus.DISPENSED, PharmacyOrderStatus.DECLINED, PharmacyOrderStatus.CANCELLED)
                : EnumSet.of(PharmacyOrderStatus.SENT, PharmacyOrderStatus.ACCEPTED, PharmacyOrderStatus.READY);
        List<PharmacyOrder> found = orders.queue(pharmacyId, statuses);
        if (closed) found = found.reversed().stream().limit(100).toList();
        return found.stream().map(o -> view(o, false)).toList();
    }

    @PreAuthorize("@pharmacyAccess.worksAt(#pharmacyId)")
    @Audited(value = AccessAction.PHARMACY_ORDER_ACCEPT, patient = "#result?.patientId()", resource = "#orderId")
    public Order accept(UUID pharmacyId, UUID orderId, AcceptRequest request) {
        PharmacyOrder order = atPharmacy(pharmacyId, orderId);
        if (order.getStatus() != PharmacyOrderStatus.SENT) throw new ConflictException("Only a new prescription can be accepted");
        long santim = request.priceEtb().movePointRight(2).longValueExact();
        order.accept(santim, blank(request.note()), Instant.now());
        com.MyChart.models.Bill bill = billing.issuePharmacyBill(order.getPatient(), order.getPharmacy(), access.currentAccount(),
                "Prescription " + order.getSerialNumber() + ": " + order.getMedicationName() + " " + order.getDose(), santim);
        if (bill != null) order.billedAs(bill.getId());
        String price = "ETB " + BillingDtos.etb(santim).toPlainString();
        notifier.patient(order.getPatient(), order.getPharmacy().getName() + " accepted your prescription",
                order.getPharmacy().getName() + " will prepare " + order.getMedicationName() + ". Price: " + price
                        + (bill != null ? ". Pay now in MyChart under Billing, or at the pharmacy." : ", paid at the pharmacy.")
                        + " We'll tell you when it's ready.", bill != null ? "billing" : "medications");
        return view(order, false);
    }

    @PreAuthorize("@pharmacyAccess.worksAt(#pharmacyId)")
    @Audited(value = AccessAction.PHARMACY_ORDER_DECLINE, patient = "#result?.patientId()", resource = "#orderId")
    public Order decline(UUID pharmacyId, UUID orderId, DeclineRequest request) {
        PharmacyOrder order = atPharmacy(pharmacyId, orderId);
        if (!order.getStatus().open()) throw new ConflictException("This order is already closed");
        releaseBill(order, "The pharmacy declined the prescription",
                "The patient already paid for this prescription. Hand it over, or contact MyChart support for a refund.");
        order.close(PharmacyOrderStatus.DECLINED, request.reason().trim(), access.currentAccount().getId(), Instant.now());
        notifier.patient(order.getPatient(), order.getPharmacy().getName() + " can't fill your prescription",
                order.getPharmacy().getName() + " can't fill " + order.getMedicationName() + ": " + request.reason().trim()
                        + ". You can send it to another pharmacy in MyChart.", "medications");
        return view(order, false);
    }

    @PreAuthorize("@pharmacyAccess.worksAt(#pharmacyId)")
    @Audited(value = AccessAction.PHARMACY_ORDER_READY, patient = "#result?.patientId()", resource = "#orderId")
    public Order ready(UUID pharmacyId, UUID orderId) {
        PharmacyOrder order = atPharmacy(pharmacyId, orderId);
        if (order.getStatus() != PharmacyOrderStatus.ACCEPTED) throw new ConflictException("Accept the prescription with a price first");
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        order.ready(code, Instant.now());
        notifier.patient(order.getPatient(), "Your medicine is ready at " + order.getPharmacy().getName(),
                order.getMedicationName() + " is ready to pick up. Show your pickup code from MyChart and your ID at the pharmacy.",
                "medications");
        return view(order, false);
    }

    @PreAuthorize("@pharmacyAccess.isPharmacistAt(#pharmacyId)")
    @Audited(value = AccessAction.PHARMACY_ORDER_DISPENSE, patient = "#result?.patientId()", resource = "#orderId")
    public Order dispense(UUID pharmacyId, UUID orderId, DispenseRequest request) {
        PharmacyOrder order = atPharmacy(pharmacyId, orderId);
        if (order.getStatus() != PharmacyOrderStatus.READY) throw new ConflictException("Mark the prescription ready first");
        if (!java.security.MessageDigest.isEqual(order.getPickupCode().getBytes(), request.pickupCode().getBytes())) {
            throw new BadRequestException("That pickup code doesn't match. Ask the patient to check MyChart.");
        }
        if (order.getBillId() != null && billing.statusOf(order.getBillId()) == com.MyChart.models.BillStatus.DUE) {
            if (request.paidWith() == null) {
                throw new BadRequestException("Not paid yet: choose how the patient paid at the counter (cash or card).");
            }
            com.MyChart.models.Bill bill = billing.lockBill(order.getBillId());
            billing.takeAtCounter(bill, request.paidWith(), request.reference(), access.currentAccount());
        }
        if (order.isRefill()) {
            Medication medication = medications.findById(order.getMedication().getId()).orElseThrow();
            if (medication.getRefillsLeft() <= 0) {
                throw new ConflictException("No refills are left on this prescription. The patient needs to ask the doctor for a refill.");
            }
            medication.setRefillsLeft(medication.getRefillsLeft() - 1);
        }
        order.close(PharmacyOrderStatus.DISPENSED, null, access.currentAccount().getId(), Instant.now());
        return view(order, false);
    }

    /** Voids an unpaid bill when a prescription closes without hand-over; refuses once the patient has paid. */
    private void releaseBill(PharmacyOrder order, String reason, String alreadyPaid) {
        if (order.getBillId() == null) return;
        com.MyChart.models.BillStatus status = billing.statusOf(order.getBillId());
        if (status == com.MyChart.models.BillStatus.PAID) throw new ConflictException(alreadyPaid);
        if (status == com.MyChart.models.BillStatus.DUE) billing.voidPharmacyBill(order.getBillId(), reason);
    }

    private PharmacyOrder atPharmacy(UUID pharmacyId, UUID orderId) {
        return orders.lock(orderId).filter(o -> o.getPharmacy().getId().equals(pharmacyId))
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
    }

    private Facility licensed(UUID pharmacyId) {
        return facilities.findById(pharmacyId)
                .filter(f -> f.getType() == com.MyChart.models.FacilityType.PHARMACY
                        && f.getStatus() == com.MyChart.models.FacilityStatus.ACTIVE
                        && f.getLicenseNumber() != null && !f.getLicenseNumber().isBlank())
                .orElseThrow(() -> new BadRequestException("Choose an active, licensed pharmacy"));
    }

    static boolean controlled(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String word : lower.split("[^a-z]+")) if (CONTROLLED.contains(word)) return true;
        return false;
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static Pharmacy pharmacy(Facility f) {
        return new Pharmacy(f.getId(), f.getName(), f.getCity(), f.getSubCity(), f.getAddressLine(), f.getPhone());
    }

    /** The pickup code is the patient's to give; pharmacy staff never see it. */
    private Order view(PharmacyOrder o, boolean forPatient) {
        Patient p = o.getPatient();
        return new Order(o.getId(), o.getSerialNumber(), o.getStatus().name(), o.getMedication().getId(), o.getMedicationName(),
                o.getDose(), o.getInstructions(), o.isRefill(), pharmacy(o.getPharmacy()),
                o.getPrescriber() == null ? null : o.getPrescriber().getDisplayName(),
                o.getPriceSantim() == null ? null : BillingDtos.etb(o.getPriceSantim()), o.getPharmacyNote(),
                forPatient && o.getStatus() == PharmacyOrderStatus.READY ? o.getPickupCode() : null,
                o.getSentAt(), o.getAcceptedAt(), o.getReadyAt(), o.getClosedAt(), p.getId(),
                p.getGivenName() + " " + p.getFamilyName(), forPatient ? null : p.getDateOfBirth(),
                o.getBillId(), payment(o), o.getBillId() == null ? null : billing.receiptOf(o.getBillId()));
    }

    /** NONE: priced at the pharmacy only; DUE, PAID or VOID for the bill in MyChart. */
    private String payment(PharmacyOrder o) {
        if (o.getBillId() == null) return o.getPriceSantim() == null ? null : "AT_PHARMACY";
        com.MyChart.models.BillStatus status = billing.statusOf(o.getBillId());
        return status == null ? null : status.name();
    }
}
