package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.dto.AcceptInvitationRequest;
import com.MyChart.dto.ProxyDtos.InviteProxyRequest;
import com.MyChart.dto.ProxyDtos.ProxyResponse;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Patient;
import com.MyChart.models.PatientProxy;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.PatientProxyRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.utils.EmailAddresses;
import com.MyChart.utils.InvitationTokens;
import com.MyChart.utils.PasswordHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Family access: letting a parent, adult child or caregiver act for a patient from their own account.
 *
 * <p>The patient grants it, or their primary doctor does (for example a parent for a young child). The proxy
 * accepts an emailed single-use link. The patient, the doctor or the proxy can end it at any time, and everything
 * the proxy does is in the patient's access log under the proxy's own email.
 */
@Service
@Transactional
public class ProxyService {
    static final Duration INVITATION_LIFETIME = Duration.ofDays(7);
    static final int MAX_PENDING = 5;
    private static final Logger logger = LoggerFactory.getLogger(ProxyService.class);

    private final PatientProxyRepository proxies;
    private final PatientRepository patients;
    private final AccountRepository accounts;
    private final PasswordHasher hasher;
    private final ClinicalAccess access;
    private final EmailService email;

    public ProxyService(PatientProxyRepository proxies, PatientRepository patients, AccountRepository accounts,
                        PasswordHasher hasher, ClinicalAccess access, EmailService email) {
        this.proxies = proxies;
        this.patients = patients;
        this.accounts = accounts;
        this.hasher = hasher;
        this.access = access;
        this.email = email;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.isPatientSelf(#patientId) or @clinicalAccess.ownsPatient(#patientId)")
    @Audited(value = AccessAction.PROXY_LIST, patient = "#patientId")
    public List<ProxyResponse> list(UUID patientId) {
        Instant now = Instant.now();
        return proxies.findByPatient_IdOrderByInvitedAtDesc(patientId).stream().map(proxy -> ProxyResponse.from(proxy, now)).toList();
    }

    @PreAuthorize("@clinicalAccess.canManageProxies(#patientId)")
    @Audited(value = AccessAction.PROXY_INVITE, patient = "#patientId", resource = "#result?.id()")
    public ProxyResponse invite(UUID patientId, InviteProxyRequest request) {
        email.requireConfigured();
        Patient patient = patients.findByIdForUpdate(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        String invited = EmailAddresses.normalize(request.email());
        if (patient.getAccount() != null && patient.getAccount().getEmail().equals(invited)) {
            throw new BadRequestException("That is the patient's own account");
        }
        Instant now = Instant.now();
        List<PatientProxy> existing = proxies.findByPatient_IdOrderByInvitedAtDesc(patientId);
        boolean taken = existing.stream().anyMatch(proxy -> (proxy.isActive() || proxy.isPendingAt(now))
                && invited.equals(proxy.getProxyAccount() == null ? proxy.getInvitedEmail() : proxy.getProxyAccount().getEmail()));
        if (taken) throw new ConflictException("This person already has, or has been invited to, family access");
        if (existing.stream().filter(proxy -> proxy.isPendingAt(now)).count() >= MAX_PENDING) {
            throw new ConflictException("Too many open invitations. Cancel one first.");
        }
        String token = InvitationTokens.generate();
        Instant expires = now.plus(INVITATION_LIFETIME);
        PatientProxy proxy = proxies.save(new PatientProxy(patient, invited, request.relationship(), InvitationTokens.hash(token),
                access.currentAccount().getId(), now, expires));
        String firstName = patient.getGivenName();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    email.sendProxyInvitation(invited, token, expires, firstName);
                } catch (RuntimeException failure) {
                    logger.error("Family access invitation email could not be sent", failure);
                }
            }
        });
        return ProxyResponse.from(proxy, now);
    }

    /** The patient, their primary doctor, or the proxy themselves can end family access. */
    @Audited(value = AccessAction.PROXY_REVOKE, patient = "#patientId", resource = "#proxyId")
    public ProxyResponse revoke(UUID patientId, UUID proxyId) {
        PatientProxy proxy = proxies.findByIdAndPatient_Id(proxyId, patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Family access not found"));
        Account me = access.currentAccount();
        boolean isProxy = proxy.getProxyAccount() != null && proxy.getProxyAccount().getId().equals(me.getId());
        if (!isProxy && !access.canManageProxies(patientId)) throw new AccessDeniedException("Access denied");
        Instant now = Instant.now();
        proxy.revoke(now);
        return ProxyResponse.from(proxy, now);
    }

    /** Anyone holding the link and the invited email can accept. A new account is created if needed. */
    public void accept(AcceptInvitationRequest request) {
        PatientProxy proxy = proxies.lockByTokenHash(InvitationTokens.hash(request.token())).orElseThrow(this::invalid);
        Instant now = Instant.now();
        String normalized = EmailAddresses.normalize(request.email());
        if (!proxy.isPendingAt(now) || !proxy.getInvitedEmail().equals(normalized)) throw invalid();
        Account account = accounts.findByEmail(normalized).map(existing -> {
            if (!existing.isEnabled() || existing.getRole() != AccountRole.PATIENT
                    || !hasher.matches(request.password(), existing.getPasswordHash())) {
                throw new BadRequestException("This invitation cannot be linked using these account details");
            }
            return existing;
        }).orElseGet(() -> accounts.saveAndFlush(new Account(normalized, hasher.hash(request.password()), AccountRole.PATIENT)));
        Patient patient = proxy.getPatient();
        if (patient.getAccount() != null && patient.getAccount().getId().equals(account.getId())) throw invalid();
        if (proxies.existsActive(patient.getId(), account.getId())) throw new ConflictException("You already have family access");
        proxy.accept(account, now);
    }

    private BadRequestException invalid() {
        return new BadRequestException("This invitation is invalid, expired, used or canceled");
    }
}
