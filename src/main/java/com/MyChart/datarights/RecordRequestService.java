package com.MyChart.datarights;

import com.MyChart.audit.Audited;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.services.ClinicalAccess;
import com.MyChart.services.Notifier;
import com.MyChart.sessions.SessionDirectory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Patients' requests about their own data. A correction goes to the patient's primary doctor, who fixes the record
 * themselves and answers; without a primary doctor it goes to MyChart's administrators. Closing a MyChart account
 * goes to the administrators: it ends the patient's sign-in, while hospitals keep the medical records they made.
 */
@Service
@Transactional
public class RecordRequestService {
    static final int MAX_OPEN_CORRECTIONS = 5;
    static final Set<String> AREAS = Set.of("Personal information", "Allergies", "Conditions", "Medications", "Test results",
            "Visits", "Bills", "Something else");

    private final RecordRequestRepository requests;
    private final PatientRepository patients;
    private final ClinicalAccess access;
    private final Notifier notifier;
    private final SessionDirectory sessions;

    public RecordRequestService(RecordRequestRepository requests, PatientRepository patients, ClinicalAccess access, Notifier notifier,
                                SessionDirectory sessions) {
        this.requests = requests;
        this.patients = patients;
        this.access = access;
        this.notifier = notifier;
        this.sessions = sessions;
    }

    public record AskRequest(@NotNull RecordRequest.Kind kind, @Size(max = 40) String area, @Size(max = 2000) String details) {}
    public record DecideRequest(@NotNull RecordRequest.Status outcome, @Size(max = 1000) String response) {}
    public record View(UUID id, UUID patientId, String patientName, RecordRequest.Kind kind, RecordRequest.Status status, String area,
                       String details, Instant createdAt, Instant decidedAt, String response, String answeredBy) {}

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    public List<View> mine(UUID patientId) {
        return requests.findTop50ByPatient_IdOrderByCreatedAtDesc(patientId).stream().map(RecordRequestService::view).toList();
    }

    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    @Audited(value = AccessAction.RECORD_REQUEST_CREATE, patient = "#patientId", resource = "#result?.id()")
    public View ask(UUID patientId, AskRequest request) {
        Patient patient = patients.findByIdForUpdate(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        Account me = access.currentAccount();
        String details = request.details() == null ? "" : request.details().trim();
        RecordRequest created;
        if (request.kind() == RecordRequest.Kind.CLOSE_ACCOUNT) {
            if (patient.getAccount() == null || !patient.getAccount().getId().equals(me.getId())) {
                throw new AccessDeniedException("Only the patient can close their own MyChart account");
            }
            if (requests.existsByPatient_IdAndKindAndStatus(patientId, RecordRequest.Kind.CLOSE_ACCOUNT, RecordRequest.Status.OPEN)) {
                throw new ConflictException("You already asked to close your account. MyChart will answer soon.");
            }
            created = new RecordRequest(patient, RecordRequest.Kind.CLOSE_ACCOUNT, null,
                    details.isEmpty() ? "Close my MyChart account." : details, me.getId(), null);
        } else {
            String area = request.area() == null ? null : request.area().trim();
            if (area == null || !AREAS.contains(area)) throw new BadRequestException("Choose what the correction is about");
            if (details.length() < 10) throw new BadRequestException("Say what is wrong and what it should say");
            if (requests.countByPatient_IdAndStatus(patientId, RecordRequest.Status.OPEN) >= MAX_OPEN_CORRECTIONS) {
                throw new ConflictException("You have " + MAX_OPEN_CORRECTIONS + " requests waiting. Wait for an answer before asking again.");
            }
            created = new RecordRequest(patient, RecordRequest.Kind.CORRECTION, area, details, me.getId(), patient.getOwner());
        }
        return view(requests.saveAndFlush(created));
    }

    /** Records that the patient downloaded their record; the download itself is built from what they can already see. */
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    @Audited(value = AccessAction.PATIENT_RECORD_EXPORT, patient = "#patientId")
    public void exported(UUID patientId) {
        patients.findById(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId)")
    public void withdraw(UUID patientId, UUID requestId) {
        RecordRequest r = requests.findById(requestId).filter(x -> x.getPatient().getId().equals(patientId))
                .orElseThrow(() -> new ResourceNotFoundException("Request not found"));
        if (r.getStatus() != RecordRequest.Status.OPEN) throw new ConflictException("This request was already answered");
        r.decide(RecordRequest.Status.WITHDRAWN, null, access.currentAccount().getId());
    }

    /** A doctor's open correction requests, from their own patients. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PROVIDER')")
    public List<View> doctorInbox() {
        return requests.openForDoctor(access.currentProvider().getId()).stream().map(RecordRequestService::view).toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public List<View> administratorInbox() {
        return requests.openForAdministrators().stream().map(RecordRequestService::view).toList();
    }

    @PreAuthorize("hasAnyRole('PROVIDER', 'PLATFORM_ADMIN')")
    @Audited(value = AccessAction.RECORD_REQUEST_DECIDE, patient = "#result?.patientId()", resource = "#requestId")
    public View decide(UUID requestId, DecideRequest request) {
        RecordRequest r = requests.findById(requestId).orElseThrow(() -> new ResourceNotFoundException("Request not found"));
        Account me = access.currentAccount();
        boolean administrator = me.getRole() == AccountRole.PLATFORM_ADMIN;
        boolean forAdministrators = r.getKind() == RecordRequest.Kind.CLOSE_ACCOUNT || r.getProvider() == null;
        if (forAdministrators ? !administrator : (me.getRole() != AccountRole.PROVIDER || !r.getProvider().getId().equals(access.currentProvider().getId()))) {
            throw new AccessDeniedException("This request is not yours to answer");
        }
        if (r.getStatus() != RecordRequest.Status.OPEN) throw new ConflictException("This request was already answered or withdrawn");
        if (request.outcome() != RecordRequest.Status.DONE && request.outcome() != RecordRequest.Status.DECLINED) {
            throw new BadRequestException("Answer with done or declined");
        }
        String response = request.response() == null ? null : request.response().trim();
        if (response != null && response.isEmpty()) response = null;
        if (request.outcome() == RecordRequest.Status.DECLINED && response == null) throw new BadRequestException("Tell the patient why");
        r.decide(request.outcome(), response, me.getId());
        Patient patient = patients.findByIdForUpdate(r.getPatient().getId()).orElseThrow();

        if (r.getKind() == RecordRequest.Kind.CORRECTION) {
            notifier.patient(patient, "Your correction request was answered", request.outcome() == RecordRequest.Status.DONE
                    ? "Your record was corrected." : "Your doctor answered your correction request.", "data");
        } else if (request.outcome() == RecordRequest.Status.DECLINED) {
            notifier.patient(patient, "About closing your MyChart account", "MyChart answered your request to close your account.", "data");
        } else {
            closeAccount(patient);
        }
        return view(r);
    }

    /** Ends the patient's sign-in for good. The medical records stay with the hospitals; the patient can be invited again. */
    private void closeAccount(Patient patient) {
        Account account = patient.getAccount();
        if (account == null) return;
        notifier.patient(patient, "Your MyChart account is closed",
                "Your MyChart account is closed. Your hospitals keep your medical records; ask them for copies.", "");
        account.disable();
        patient.setAccount(null);
        sessions.endAll(account.getEmail(), null);
    }

    private static View view(RecordRequest r) {
        Patient p = r.getPatient();
        Provider doctor = r.getProvider();
        return new View(r.getId(), p.getId(), p.getGivenName() + " " + p.getFamilyName(), r.getKind(), r.getStatus(), r.getArea(),
                r.getDetails(), r.getCreatedAt(), r.getDecidedAt(), r.getResponse(),
                r.getStatus() == RecordRequest.Status.OPEN || r.getStatus() == RecordRequest.Status.WITHDRAWN ? null
                        : doctor != null && r.getKind() == RecordRequest.Kind.CORRECTION ? doctor.getDisplayName() : "MyChart Ethiopia");
    }
}
