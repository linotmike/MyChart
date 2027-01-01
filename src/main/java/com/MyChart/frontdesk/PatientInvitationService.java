package com.MyChart.frontdesk;

import com.MyChart.audit.Audited;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.exceptions.ServiceUnavailableException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Patient;
import com.MyChart.organizations.Organization;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.InvitationRepository;
import com.MyChart.repositories.PatientRepository;
import com.MyChart.services.ClinicalAccess;
import com.MyChart.services.EmailService;
import com.MyChart.sms.SmsGateway;
import com.MyChart.utils.EmailAddresses;
import com.MyChart.utils.InvitationTokens;
import com.MyChart.utils.PasswordHasher;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * The front desk invites a patient it registered to open their MyChart account, by email or by text. The link is
 * single-use, lasts 7 days, and is never stored: texts go straight to the SMS provider, not to the text history.
 * Accepting needs the patient's date of birth as well, so a forwarded link alone is not enough.
 */
@Service
public class PatientInvitationService {
    private static final Logger logger = LoggerFactory.getLogger(PatientInvitationService.class);
    static final Duration VALIDITY = Duration.ofDays(7);
    static final int PER_DAY = 5;

    private final PatientInvitationRepository invitations;
    private final PatientRegistrationRepository registrations;
    private final PatientRepository patients;
    private final AccountRepository accounts;
    private final InvitationRepository doctorInvitations;
    private final ClinicalAccess access;
    private final EmailService email;
    private final SmsGateway sms;
    private final PasswordHasher hasher;
    private final TransactionTemplate transactions;
    private final URI frontend;

    public PatientInvitationService(PatientInvitationRepository invitations, PatientRegistrationRepository registrations,
                                    PatientRepository patients, AccountRepository accounts, InvitationRepository doctorInvitations,
                                    ClinicalAccess access, EmailService email, SmsGateway sms, PasswordHasher hasher,
                                    TransactionTemplate transactions,
                                    @org.springframework.beans.factory.annotation.Value("${mychart.frontend-url}") URI frontend) {
        this.invitations = invitations;
        this.registrations = registrations;
        this.patients = patients;
        this.accounts = accounts;
        this.doctorInvitations = doctorInvitations;
        this.access = access;
        this.email = email;
        this.sms = sms;
        this.hasher = hasher;
        this.transactions = transactions;
        this.frontend = frontend;
    }

    public record InviteRequest(@NotNull PatientInvitation.Channel channel, @Email @Size(max = 254) String email) {}
    public record Sent(UUID id, PatientInvitation.Channel channel, String sentTo, Instant expiresAt) {}
    public record PreviewRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {}
    public record Preview(String hospital, String firstName, PatientInvitation.Channel channel, boolean emailFixed) {}
    public record AcceptRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
                                @NotBlank @Email @Size(max = 254) String email,
                                @NotBlank @Size(min = 12, max = 72) String password,
                                @NotNull LocalDate dateOfBirth) {
        @AssertTrue(message = "Password must not exceed 72 UTF-8 bytes")
        public boolean isPasswordWithinByteLimit() {
            return password == null || PasswordHasher.withinByteLimit(password);
        }
    }

    /** What the front desk sees about an invitation that is still open. */
    public record Pending(PatientInvitation.Channel channel, String sentTo, Instant sentAt, Instant expiresAt) {}

    @PreAuthorize("@clinicalAccess.isFrontDeskAt(#organizationId)")
    @Audited(value = AccessAction.FRONT_DESK_PATIENT_INVITE, patient = "#patientId", resource = "#organizationId")
    public Sent invite(UUID organizationId, UUID patientId, InviteRequest request) {
        String token = InvitationTokens.generate();
        PatientInvitation created = Objects.requireNonNull(transactions.execute(status -> {
            PatientRegistration registration = registrations.findByPatient_IdAndOrganization_Id(patientId, organizationId)
                    .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
            Patient patient = patients.findByIdForUpdate(patientId).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
            if (patient.getAccount() != null) throw new ConflictException("This patient already uses MyChart.");
            if (invitations.countByPatient_IdAndCreatedAtAfter(patientId, Instant.now().minus(Duration.ofDays(1))) >= PER_DAY) {
                throw new ConflictException("This patient was invited " + PER_DAY + " times today. Try again tomorrow.");
            }
            String to = null, last4 = null;
            if (request.channel() == PatientInvitation.Channel.EMAIL) {
                if (request.email() == null || request.email().isBlank()) throw new BadRequestException("Enter the patient's email address");
                email.requireConfigured();
                to = EmailAddresses.normalize(request.email());
                accounts.findByEmail(to).ifPresent(account -> {
                    if (account.getRole() != AccountRole.PATIENT || !account.isEnabled()
                            || patients.findByAccount_Id(account.getId()).isPresent()) {
                        throw new ConflictException("This email address already belongs to another MyChart account. Use another one, or send a text.");
                    }
                });
            } else {
                String phone = patient.getPhoneNumber();
                if (phone == null || phone.isBlank()) throw new BadRequestException("Add the patient's mobile phone number first, or send an email.");
                last4 = phone.substring(Math.max(0, phone.length() - 4));
            }
            Instant now = Instant.now();
            invitations.openFor(patientId).forEach(i -> i.revoke(now));
            return invitations.saveAndFlush(new PatientInvitation(registration.getOrganization(), patient, request.channel(), to, last4,
                    InvitationTokens.hash(token), access.currentAccount().getId(), now.plus(VALIDITY)));
        }));
        String hospital = created.getOrganization().getName();
        String link = frontend + "#join=" + token;
        try {
            if (created.getChannel() == PatientInvitation.Channel.EMAIL) {
                email.sendPatientInvitation(created.getEmail(), link, created.getExpiresAt(), hospital);
            } else {
                Patient patient = patients.findById(patientId).orElseThrow();
                sms.send(patient.getPhoneNumber(), "MyChart Ethiopia: " + hospital + " invites you to see your visits, results and bills. "
                        + "Open " + link + " within 7 days. You will need your date of birth. Do not share this link.");
            }
        } catch (MailException | SmsGateway.SmsException failure) {
            transactions.executeWithoutResult(status -> invitations.findById(created.getId()).orElseThrow().revoke(Instant.now()));
            logger.warn("Patient invitation {} could not be delivered by {}; revoked", created.getId(), created.getChannel());
            throw new ServiceUnavailableException(created.getChannel() == PatientInvitation.Channel.EMAIL
                    ? "The email could not be sent. Try again, or send a text." : "The text could not be sent. Try again, or send an email.");
        }
        transactions.executeWithoutResult(status -> invitations.findById(created.getId()).orElseThrow().delivered(Instant.now()));
        return new Sent(created.getId(), created.getChannel(), sentTo(created), created.getExpiresAt());
    }

    /** The open invitation the front desk sees on the patient page, if any. */
    @Transactional(readOnly = true)
    public Pending pending(UUID organizationId, UUID patientId) {
        return invitations.pending(organizationId, patientId, Instant.now()).stream().findFirst()
                .map(i -> new Pending(i.getChannel(), sentTo(i), i.getDeliveredAt(), i.getExpiresAt())).orElse(null);
    }

    /** What the person opening the link sees before they accept: the hospital and their first name, nothing more. */
    @Transactional(readOnly = true)
    public Preview preview(PreviewRequest request) {
        PatientInvitation i = invitations.findByTokenHash(InvitationTokens.hash(request.token()))
                .filter(found -> found.usable(Instant.now())).orElseThrow(PatientInvitationService::invalid);
        return new Preview(i.getOrganization().getName(), i.getPatient().getGivenName(), i.getChannel(), i.getEmail() != null);
    }

    /** Opens the patient's MyChart account and links it to their record. */
    @Transactional(noRollbackFor = BadRequestException.class)
    public void accept(AcceptRequest request) {
        Instant now = Instant.now();
        PatientInvitation invitation = invitations.findForUpdate(InvitationTokens.hash(request.token()))
                .filter(i -> i.usable(now)).orElseThrow(PatientInvitationService::invalid);
        String to = EmailAddresses.normalize(request.email());
        if (invitation.getEmail() != null && !invitation.getEmail().equals(to)) throw invalid();
        Patient patient = patients.findByIdForUpdate(invitation.getPatient().getId()).orElseThrow(PatientInvitationService::invalid);
        if (!request.dateOfBirth().equals(patient.getDateOfBirth())) {
            invitation.failedAttempt(now);
            throw new BadRequestException(invitation.getRevokedAt() != null
                    ? "That date of birth doesn't match, too many times. Ask the hospital for a new invitation."
                    : "That date of birth doesn't match the hospital's record. Check it and try again.");
        }
        if (patient.getAccount() != null) throw new ConflictException("You already have a MyChart account. Sign in instead.");
        Account account = accounts.findByEmail(to).map(existing -> {
            if (existing.getRole() != AccountRole.PATIENT || !existing.isEnabled()
                    || !hasher.matches(request.password(), existing.getPasswordHash())
                    || patients.findByAccount_Id(existing.getId()).isPresent()) {
                throw new BadRequestException("This email already has a MyChart account. Use its password, or another email address.");
            }
            return existing;
        }).orElseGet(() -> accounts.saveAndFlush(new Account(to, hasher.hash(request.password()), AccountRole.PATIENT)));
        patient.setAccount(account);
        invitation.consume(now);
        invitations.openFor(patient.getId()).stream().filter(i -> !i.getId().equals(invitation.getId())).forEach(i -> i.revoke(now));
        doctorInvitations.findByPatient_IdAndUsedAtIsNullAndRevokedAtIsNull(patient.getId()).forEach(i -> i.revoke(now));
    }

    private static String sentTo(PatientInvitation i) {
        if (i.getChannel() == PatientInvitation.Channel.EMAIL) return i.getEmail();
        return "phone ending " + i.getPhoneLast4();
    }

    private static BadRequestException invalid() {
        return new BadRequestException("This invitation is invalid, expired or already used. Ask the hospital for a new one.");
    }
}
