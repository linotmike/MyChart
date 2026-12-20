package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.dto.MessagingDtos.MessageResponse;
import com.MyChart.dto.MessagingDtos.ReplyRequest;
import com.MyChart.dto.MessagingDtos.StartThreadRequest;
import com.MyChart.dto.MessagingDtos.ThreadDetail;
import com.MyChart.dto.MessagingDtos.ThreadSummary;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Message;
import com.MyChart.models.MessageThread;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import com.MyChart.repositories.MessageRepository;
import com.MyChart.repositories.MessageThreadRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.repositories.ProviderRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Secure messages between a patient and the providers on their care team.
 *
 * <p>A provider can message, and read threads with, only patients they own or were granted. If that access
 * is revoked, the patient keeps the thread but neither side can add to it.
 */
@Service
@Transactional
public class MessagingService {
    private final MessageThreadRepository threads;
    private final MessageRepository messages;
    private final PatientRepository patients;
    private final ProviderRepository providers;
    private final ClinicalAccess access;
    private final Notifier notifier;

    public MessagingService(MessageThreadRepository threads, MessageRepository messages, PatientRepository patients,
                            ProviderRepository providers, ClinicalAccess access, Notifier notifier) {
        this.threads = threads;
        this.messages = messages;
        this.patients = patients;
        this.providers = providers;
        this.access = access;
        this.notifier = notifier;
    }

    @Transactional(readOnly = true)
    @Audited(AccessAction.MESSAGE_LIST)
    public List<ThreadSummary> threads() {
        Account account = access.currentAccount();
        boolean patientSide = account.getRole() == AccountRole.PATIENT;
        List<MessageThread> found;
        if (patientSide) {
            // The patient's own conversations, and those of family members they act for.
            found = patients.findActedFor(account.getId()).stream()
                    .flatMap(patient -> threads.findTop100ByPatient_IdOrderByLastMessageAtDesc(patient.getId()).stream())
                    .sorted(java.util.Comparator.comparing(MessageThread::getLastMessageAt).reversed()).toList();
        } else if (account.getRole() == AccountRole.PROVIDER) {
            Provider provider = access.currentProvider();
            found = threads.findTop100ByProvider_IdOrderByLastMessageAtDesc(provider.getId()).stream()
                    .filter(thread -> access.providerHasPatient(provider.getId(), thread.getPatient())).toList();
        } else {
            throw new AccessDeniedException("Access denied");
        }
        return found.stream().map(thread -> ThreadSummary.from(thread, patientSide,
                messages.findFirstByThread_IdOrderBySentAtDesc(thread.getId()).map(Message::getBody).orElse(null))).toList();
    }

    @Audited(value = AccessAction.MESSAGE_SEND, patient = "#result?.patientId()", resource = "#result?.id()")
    public ThreadDetail start(StartThreadRequest request) {
        Account account = access.currentAccount();
        Patient patient;
        Provider provider;
        if (account.getRole() == AccountRole.PATIENT) {
            // A proxy names the family member they are writing for; otherwise it is the patient's own record.
            patient = (request.patientId() == null ? patients.findByAccount_Id(account.getId())
                    : patients.findById(request.patientId()).filter(found -> patients.existsActedFor(found.getId(), account.getId())))
                    .orElseThrow(() -> new AccessDeniedException("Access denied"));
            if (request.providerId() == null) throw new BadRequestException("Choose who to send the message to");
            provider = providers.findById(request.providerId())
                    .filter(found -> access.providerHasPatient(found.getId(), patient))
                    .orElseThrow(() -> new BadRequestException("You can only message providers on your care team"));
        } else if (account.getRole() == AccountRole.PROVIDER) {
            provider = access.currentProvider();
            if (request.patientId() == null) throw new BadRequestException("Choose a patient");
            patient = patients.findById(request.patientId())
                    .filter(found -> access.providerHasPatient(provider.getId(), found))
                    .orElseThrow(() -> new AccessDeniedException("Access denied"));
        } else {
            throw new AccessDeniedException("Access denied");
        }
        Instant now = Instant.now();
        MessageThread thread = threads.save(new MessageThread(patient, provider, request.subject().trim(), account.getId(), now));
        add(thread, account, request.body(), now);
        return detail(thread, account);
    }

    @Audited(value = AccessAction.MESSAGE_READ, patient = "#result?.patientId()", resource = "#threadId")
    public ThreadDetail thread(UUID threadId) {
        MessageThread thread = accessible(threadId);
        Account account = access.currentAccount();
        thread.markRead(account.getRole() == AccountRole.PATIENT, Instant.now());
        return detail(thread, account);
    }

    @Audited(value = AccessAction.MESSAGE_SEND, patient = "#result?.patientId()", resource = "#threadId")
    public ThreadDetail reply(UUID threadId, ReplyRequest request) {
        MessageThread thread = accessible(threadId);
        if (!access.providerHasPatient(thread.getProvider().getId(), thread.getPatient())) {
            throw new BadRequestException("This provider no longer has access to the record, so the conversation is closed");
        }
        Account account = access.currentAccount();
        add(thread, account, request.body(), Instant.now());
        return detail(thread, account);
    }

    private void add(MessageThread thread, Account sender, String body, Instant at) {
        boolean fromPatient = sender.getRole() == AccountRole.PATIENT;
        messages.save(new Message(thread, sender.getId(), fromPatient, body.strip(), at));
        thread.received(fromPatient, at);
        if (fromPatient) {
            Account provider = thread.getProvider().getAccount();
            notifier.afterCommit(provider == null ? null : provider.getEmail(), "New patient message in MyChart Ethiopia",
                    "A patient sent you a message.", "inbox");
        } else {
            notifier.patient(thread.getPatient(), "You have a new message in MyChart Ethiopia",
                    "Your care team sent you a message.", "messages");
        }
    }

    private MessageThread accessible(UUID threadId) {
        MessageThread thread = threads.findById(threadId).orElseThrow(() -> new ResourceNotFoundException("Conversation not found"));
        if (!access.canAccessThread(thread)) throw new AccessDeniedException("Access denied");
        return thread;
    }

    private ThreadDetail detail(MessageThread thread, Account viewer) {
        List<MessageResponse> list = messages.findByThread_IdOrderBySentAtAsc(thread.getId()).stream()
                .map(MessageResponse::from).toList();
        boolean open = access.providerHasPatient(thread.getProvider().getId(), thread.getPatient());
        return new ThreadDetail(thread.getId(), thread.getSubject(), thread.getPatient().getId(),
                thread.getPatient().getGivenName() + " " + thread.getPatient().getFamilyName(), thread.getProvider().getId(),
                thread.getProvider().getDisplayName(), open && viewer.isEnabled(), list);
    }
}
