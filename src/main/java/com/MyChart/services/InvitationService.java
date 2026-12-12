package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.models.AccessAction;
import com.MyChart.dto.AcceptInvitationRequest;
import com.MyChart.dto.InvitationResponse;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.exceptions.ServiceUnavailableException;
import com.MyChart.models.*;
import com.MyChart.repositories.*;
import com.MyChart.utils.EmailAddresses;
import com.MyChart.utils.InvitationTokens;
import com.MyChart.utils.PasswordHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class InvitationService {
    private static final Logger logger = LoggerFactory.getLogger(InvitationService.class);
    private final ClinicalAccess access;
    private final InvitationRepository invitations;
    private final ProviderRepository providers;
    private final PatientRepository patients;
    private final AccountRepository accounts;
    private final StaffMembershipRepository memberships;
    private final PasswordHasher hasher;
    private final EmailService email;
    private final TransactionTemplate transactions;
    private final Duration validity;

    public InvitationService(ClinicalAccess access, InvitationRepository invitations, ProviderRepository providers,
            PatientRepository patients, AccountRepository accounts, StaffMembershipRepository memberships,
            PasswordHasher hasher, EmailService email, TransactionTemplate transactions,
            @Value("${mychart.invitations.validity-hours}") long validityHours) {
        this.access = access;
        this.invitations = invitations;
        this.providers = providers;
        this.patients = patients;
        this.accounts = accounts;
        this.memberships = memberships;
        this.hasher = hasher;
        this.email = email;
        this.transactions = transactions;
        if (validityHours <= 0) throw new IllegalArgumentException("Invitation validity must be positive");
        this.validity = Duration.ofHours(validityHours);
    }

    @PreAuthorize("@clinicalAccess.ownsPatient(#patientId)")
    @Audited(value = AccessAction.PATIENT_INVITE, patient = "#patientId", resource = "#result?.id()")
    public InvitationResponse invitePatient(UUID patientId, String recipient) {
        return issue(patientId, recipient, AccountRole.PATIENT);
    }

    @PreAuthorize("hasRole('PROVIDER')")
    public InvitationResponse inviteStaff(String recipient) {
        return issue(null, recipient, AccountRole.STAFF);
    }

    private InvitationResponse issue(UUID patientId, String recipient, AccountRole role) {
        email.requireConfigured();
        String normalized = EmailAddresses.normalize(recipient);
        String token = InvitationTokens.generate();
        Invitation created = Objects.requireNonNull(transactions.execute(status -> {
            Provider provider = providers.findByIdForUpdate(access.currentProvider().getId())
                    .orElseThrow(() -> new AccessDeniedException("Approved provider required"));
            Patient patient = patientId == null ? null : patients.findByIdForUpdate(patientId)
                    .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
            if (patient != null && (patient.getOwner() == null
                    || !patient.getOwner().getId().equals(provider.getId()))) {
                throw new AccessDeniedException("Only the owning provider can invite this patient");
            }
            if (patient != null && patient.getAccount() != null) {
                throw new ConflictException("Patient already has a linked account");
            }
            accounts.findByEmail(normalized).ifPresent(account -> {
                if (account.getRole() != role || !account.isEnabled()
                        || role == AccountRole.PATIENT && patients.findByAccount_Id(account.getId()).isPresent()) {
                    throw new ConflictException("Email already belongs to an incompatible or linked account");
                }
                if (role == AccountRole.STAFF
                        && memberships.existsByProvider_IdAndStaff_Id(provider.getId(), account.getId())) {
                    throw new ConflictException("Staff member already belongs to this provider");
                }
            });
            var previous = patient == null
                    ? invitations.findByProvider_IdAndEmailAndUsedAtIsNullAndRevokedAtIsNull(provider.getId(), normalized)
                    : invitations.findByPatient_IdAndUsedAtIsNullAndRevokedAtIsNull(patientId);
            previous.forEach(invitation -> invitation.revoke(Instant.now()));
            return invitations.saveAndFlush(new Invitation(provider, patient, normalized, role,
                    InvitationTokens.hash(token), Instant.now().plus(validity)));
        }));
        // Commit the invitation before contacting SMTP, so delivered links refer to persisted records.
        try {
            email.sendInvitation(normalized, token, created.getExpiresAt());
        } catch (MailException exception) {
            transactions.executeWithoutResult(status -> invitations.findById(created.getId())
                    .orElseThrow().revoke(Instant.now()));
            logger.warn("Invitation email delivery failed; invitation {} revoked", created.getId());
            throw new ServiceUnavailableException("Invitation email could not be sent. Check SMTP settings and retry.");
        }
        transactions.executeWithoutResult(status -> invitations.findById(created.getId())
                .orElseThrow().markDelivered(Instant.now()));
        return new InvitationResponse(created.getId(), created.getExpiresAt(), "SENT");
    }

    @Transactional
    public void accept(AcceptInvitationRequest request) {
        String hash = InvitationTokens.hash(request.token());
        UUID providerId = invitations.findProviderIdByTokenHash(hash).orElseThrow(this::invalidInvitation);
        providers.findByIdForUpdate(providerId).orElseThrow(this::invalidInvitation);
        Invitation invitation = invitations.findForUpdate(hash).orElseThrow(this::invalidInvitation);
        Instant now = Instant.now();
        String normalized = EmailAddresses.normalize(request.email());
        if (invitation.getUsedAt() != null || invitation.getRevokedAt() != null
                || invitation.getDeliveredAt() == null || !invitation.getExpiresAt().isAfter(now)
                || !invitation.getEmail().equals(normalized)
                || invitation.getProvider().getAccount() == null
                || !invitation.getProvider().getAccount().isEnabled()
                || invitation.getProvider().getAccount().getRole() != AccountRole.PROVIDER) {
            throw invalidInvitation();
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)
                && !authentication.getName().equals(normalized)) {
            throw new AccessDeniedException("Sign out before accepting an invitation for a different account");
        }
        AccountRole role = invitation.getRole();
        if (role != AccountRole.PATIENT && role != AccountRole.STAFF) throw invalidInvitation();
        Account account = accounts.findByEmail(normalized).map(existing -> {
            if (!existing.isEnabled() || existing.getRole() != role
                    || !hasher.matches(request.password(), existing.getPasswordHash())) {
                throw new BadRequestException("Invitation cannot be linked using these account credentials");
            }
            return existing;
        }).orElseGet(() -> accounts.saveAndFlush(new Account(normalized, hasher.hash(request.password()), role)));
        if (role == AccountRole.PATIENT) {
            if (invitation.getPatient() == null) throw invalidInvitation();
            Patient patient = patients.findByIdForUpdate(invitation.getPatient().getId())
                    .orElseThrow(this::invalidInvitation);
            if (patient.getOwner() == null || !patient.getOwner().getId().equals(providerId)) {
                throw invalidInvitation();
            }
            if (patient.getAccount() != null || patients.findByAccount_Id(account.getId()).isPresent()) {
                throw new ConflictException("Patient or account is already linked");
            }
            patient.setAccount(account);
            invitations.findByPatient_IdAndUsedAtIsNullAndRevokedAtIsNull(patient.getId()).stream()
                    .filter(other -> !other.getId().equals(invitation.getId())).forEach(other -> other.revoke(now));
        } else {
            if (memberships.existsByProvider_IdAndStaff_Id(invitation.getProvider().getId(), account.getId())) {
                throw new ConflictException("Staff membership already exists");
            }
            memberships.saveAndFlush(new StaffMembership(invitation.getProvider(), account));
            invitations.findByProvider_IdAndEmailAndUsedAtIsNullAndRevokedAtIsNull(
                    invitation.getProvider().getId(), normalized).stream()
                    .filter(other -> !other.getId().equals(invitation.getId())).forEach(other -> other.revoke(now));
        }
        invitation.consume(now);
    }

    private BadRequestException invalidInvitation() {
        return new BadRequestException("Invitation is invalid, expired, used, or unavailable");
    }
}
