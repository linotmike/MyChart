package com.MyChart.connect;

import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Facility;
import com.MyChart.models.Patient;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.services.ClinicalAccess;
import com.MyChart.utils.EmailAddresses;
import com.MyChart.utils.PasswordHasher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Activation codes: how a patient joins MyChart from a clinic visit, as with MyChart elsewhere. The clinic prints
 * a code (from MyChart, or its own EMR asks for one) on the visit summary; the patient enters it with their date of
 * birth, an email and a password. A code works once and expires after 30 days.
 */
@Service
public class ActivationService {
    public static final Duration VALID_FOR = Duration.ofDays(30);
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_FAILURES_PER_ADDRESS = 10;
    private static final Duration FAILURE_WINDOW = Duration.ofMinutes(15);
    private static final String NO_MATCH = "That activation code and date of birth don't match. Check the code on your visit summary.";

    public record IssuedCode(String code, Instant expiresAt) {}

    public record ActivationRequest(String code, LocalDate dateOfBirth, String email, String password) {}

    private final ActivationCodeRepository codes;
    private final PatientRepository patients;
    private final PatientIdentifierRepository identifiers;
    private final FacilityRepository facilities;
    private final AccountRepository accounts;
    private final PasswordHasher hasher;
    private final ClinicalAccess access;
    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

    public ActivationService(ActivationCodeRepository codes, PatientRepository patients, PatientIdentifierRepository identifiers,
                             FacilityRepository facilities, AccountRepository accounts, PasswordHasher hasher, ClinicalAccess access) {
        this.codes = codes;
        this.patients = patients;
        this.identifiers = identifiers;
        this.facilities = facilities;
        this.accounts = accounts;
        this.hasher = hasher;
        this.access = access;
    }

    /** A doctor with the patient's chart open prints a code for them. */
    @Transactional
    @PreAuthorize("@clinicalAccess.canWriteEncounter(#patientId)")
    public IssuedCode issueFromChart(UUID patientId) {
        Patient patient = patients.findByIdForUpdate(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        return issue(patient, access.currentProvider().getDisplayName());
    }

    /** A connected facility's EMR asks for a code to print on the visit summary. */
    @Transactional
    public IssuedCode issueForFacility(UUID facilityId, String emrPatientId) {
        Facility facility = facilities.findById(facilityId).orElseThrow();
        Patient patient = identifiers.findByFacility_IdAndSystemAndValue(facilityId, PatientIdentifier.RESOURCE_ID, emrPatientId)
                .map(PatientIdentifier::getPatient)
                .orElseThrow(() -> new FhirImportException("not-found", "Patient/" + emrPatientId + " has not been sent yet"));
        return issue(patients.findByIdForUpdate(patient.getId()).orElseThrow(), facility.getName());
    }

    private IssuedCode issue(Patient patient, String issuedBy) {
        if (patient.getAccount() != null) throw new ConflictException("This patient already has a MyChart account");
        Instant now = Instant.now();
        codes.retire(patient.getId(), now);
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            if (i > 0 && i % 4 == 0) code.append('-');
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        Instant expires = now.plus(VALID_FOR);
        codes.save(new ActivationCode(patient, IntegrationKeyService.hash(normalize(code.toString())), issuedBy, now, expires));
        return new IssuedCode(code.toString(), expires);
    }

    /** Creates the patient's account. The same answer for a wrong code and a wrong birth date. */
    @Transactional
    public void activate(ActivationRequest request, String address) {
        Instant now = Instant.now();
        if (blocked(address, now)) {
            throw new TooManyAttemptsException("Too many tries. Wait 15 minutes, or ask your clinic for a new code.");
        }
        String clean = request.code() == null ? "" : normalize(request.code());
        ActivationCode code = clean.length() == 12 ? codes.findForUpdate(IntegrationKeyService.hash(clean)).orElse(null) : null;
        if (code == null || !code.usableAt(now) || request.dateOfBirth() == null
                || !request.dateOfBirth().equals(code.getPatient().getDateOfBirth())) {
            fail(address, now);
            throw new BadRequestException(NO_MATCH);
        }
        Patient patient = patients.findByIdForUpdate(code.getPatient().getId()).orElseThrow();
        if (patient.getAccount() != null) throw new ConflictException("This record already has a MyChart account. Log in instead.");
        if (request.email() == null || !request.email().matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || request.email().length() > 254) {
            throw new BadRequestException("Enter a valid email address");
        }
        String email = EmailAddresses.normalize(request.email());
        if (accounts.findByEmail(email).isPresent()) {
            throw new ConflictException("That email already has a MyChart account. Use another, or log in and ask your clinic to link it.");
        }
        String password = request.password() == null ? "" : request.password();
        if (password.length() < 12 || !PasswordHasher.withinByteLimit(password)) {
            throw new BadRequestException("Use a password of at least 12 characters");
        }
        Account account = accounts.save(new Account(email, hasher.hash(password), AccountRole.PATIENT));
        patient.setAccount(account);
        code.setUsedAt(now);
    }

    static String normalize(String code) {
        return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    private boolean blocked(String address, Instant now) {
        Deque<Instant> recent = failures.get(address == null ? "" : address);
        if (recent == null) return false;
        synchronized (recent) {
            while (!recent.isEmpty() && recent.peekFirst().isBefore(now.minus(FAILURE_WINDOW))) recent.pollFirst();
            return recent.size() >= MAX_FAILURES_PER_ADDRESS;
        }
    }

    private void fail(String address, Instant now) {
        if (failures.size() > 50_000) failures.clear();
        Deque<Instant> recent = failures.computeIfAbsent(address == null ? "" : address, key -> new ArrayDeque<>());
        synchronized (recent) {
            recent.addLast(now);
        }
    }

    /** Answered with 429. */
    public static class TooManyAttemptsException extends RuntimeException {
        public TooManyAttemptsException(String message) {
            super(message);
        }
    }
}
