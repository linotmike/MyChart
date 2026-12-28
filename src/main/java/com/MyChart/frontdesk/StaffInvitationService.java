package com.MyChart.frontdesk;

import com.MyChart.audit.Audited;
import com.MyChart.dto.AcceptInvitationRequest;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.exceptions.ServiceUnavailableException;
import com.MyChart.models.AccessAction;
import com.MyChart.models.AccessOutcome;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.FacilityStatus;
import com.MyChart.models.Provider;
import com.MyChart.organizations.Organization;
import com.MyChart.organizations.OrganizationMember;
import com.MyChart.organizations.OrganizationMemberRepository;
import com.MyChart.organizations.OrganizationRepository;
import com.MyChart.organizations.OrganizationRole;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.services.AccessLogService;
import com.MyChart.services.ClinicalAccess;
import com.MyChart.services.EmailService;
import com.MyChart.utils.EmailAddresses;
import com.MyChart.utils.InvitationTokens;
import com.MyChart.utils.PasswordHasher;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Organization administrators invite people to their staff by email, with a role. Accepting creates a MyChart staff
 * account, or adds an existing doctor or staff account, and makes them a member. No patient record opens by itself.
 */
@Service
public class StaffInvitationService {
    private static final Logger logger = LoggerFactory.getLogger(StaffInvitationService.class);
    private static final Duration VALIDITY = Duration.ofHours(72);
    private static final Map<OrganizationRole, String> ROLE_NAMES = Map.of(OrganizationRole.ADMIN, "an administrator",
            OrganizationRole.CLINICIAN, "a clinician", OrganizationRole.FRONT_DESK, "front desk staff",
            OrganizationRole.BILLING, "billing staff", OrganizationRole.PHARMACIST, "a pharmacist");

    private final OrganizationInvitationRepository invitations;
    private final OrganizationRepository organizations;
    private final OrganizationMemberRepository members;
    private final AccountRepository accounts;
    private final ClinicalAccess access;
    private final EmailService email;
    private final PasswordHasher hasher;
    private final TransactionTemplate transactions;
    private final AccessLogService log;
    private com.MyChart.repositories.FacilityRepository facilities;
    private com.MyChart.repositories.ProviderRepository providers;
    private com.MyChart.repositories.ProviderFacilityAffiliationRepository affiliations;
    private com.MyChart.repositories.ProviderApplicationRepository applications;

    @org.springframework.beans.factory.annotation.Autowired
    void setDoctorRepositories(com.MyChart.repositories.FacilityRepository facilities, com.MyChart.repositories.ProviderRepository providers,
                               com.MyChart.repositories.ProviderFacilityAffiliationRepository affiliations,
                               com.MyChart.repositories.ProviderApplicationRepository applications) {
        this.facilities = facilities;
        this.providers = providers;
        this.affiliations = affiliations;
        this.applications = applications;
    }

    public StaffInvitationService(OrganizationInvitationRepository invitations, OrganizationRepository organizations,
                                  OrganizationMemberRepository members, AccountRepository accounts, ClinicalAccess access,
                                  EmailService email, PasswordHasher hasher, TransactionTemplate transactions, AccessLogService log) {
        this.invitations = invitations;
        this.organizations = organizations;
        this.members = members;
        this.accounts = accounts;
        this.access = access;
        this.email = email;
        this.hasher = hasher;
        this.transactions = transactions;
        this.log = log;
    }

    public record InviteRequest(@NotBlank @Email @Size(max = 254) String email, @NotNull OrganizationRole role) {}
    public record PendingInvitation(UUID id, String email, OrganizationRole role, Instant sentAt, Instant expiresAt, String doctorName) {}
    /** A doctor invited by their hospital, which vouches for the licence it checked. */
    public record DoctorInviteRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 120) String displayName,
                                      @NotBlank @Size(max = 60) String licenseNumber, @NotNull UUID facilityId) {}

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.ORGANIZATION_STAFF_INVITE, resource = "#organizationId")
    public PendingInvitation invite(UUID organizationId, InviteRequest request) {
        return issue(organizationId, request.email(), request.role(), null);
    }

    /**
     * The hospital invites one of its doctors and vouches for the licence it checked. Accepting creates a MyChart
     * doctor account working at the chosen facility, without review by the MyChart team.
     */
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.ORGANIZATION_DOCTOR_INVITE, resource = "#organizationId")
    public PendingInvitation inviteDoctor(UUID organizationId, DoctorInviteRequest request) {
        return issue(organizationId, request.email(), OrganizationRole.CLINICIAN, request);
    }

    private PendingInvitation issue(UUID organizationId, String rawEmail, OrganizationRole role, DoctorInviteRequest doctor) {
        email.requireConfigured();
        String to = EmailAddresses.normalize(rawEmail);
        String token = InvitationTokens.generate();
        UUID by = access.currentAccount().getId();
        OrganizationInvitation created = Objects.requireNonNull(transactions.execute(status -> {
            Organization organization = organizations.findById(organizationId)
                    .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
            if (organization.getStatus() != FacilityStatus.ACTIVE) throw new ConflictException("This organization is suspended");
            accounts.findByEmail(to).ifPresent(account -> {
                if (account.getRole() != AccountRole.STAFF && account.getRole() != AccountRole.PROVIDER) {
                    throw new ConflictException("This email belongs to a patient or administrator account. Use a work email.");
                }
                if (doctor != null && account.getRole() != AccountRole.PROVIDER) {
                    throw new ConflictException("This email belongs to a staff account, not a doctor. Use the doctor's own email.");
                }
                members.findByOrganization_IdAndAccount_Id(organizationId, account.getId())
                        .filter(OrganizationMember::isActive)
                        .ifPresent(member -> { throw new ConflictException("Already a member of this organization"); });
            });
            Instant now = Instant.now();
            invitations.findOpen(organizationId, to).forEach(previous -> previous.revoke(now));
            OrganizationInvitation invitation = new OrganizationInvitation(organization, to, role,
                    InvitationTokens.hash(token), by, now.plus(VALIDITY));
            if (doctor != null) {
                com.MyChart.models.Facility place = facilities.findById(doctor.facilityId())
                        .filter(f -> f.getOrganization() != null && f.getOrganization().getId().equals(organizationId))
                        .orElseThrow(() -> new ResourceNotFoundException("Facility not found in this organization"));
                if (place.getStatus() != FacilityStatus.ACTIVE || place.getType() == com.MyChart.models.FacilityType.PHARMACY) {
                    throw new BadRequestException("Choose an active hospital or clinic facility");
                }
                invitation.forDoctor(doctor.displayName().trim(), doctor.licenseNumber().trim(), place);
            }
            return invitations.saveAndFlush(invitation);
        }));
        Organization invitedTo = transactions.execute(status -> organizations.findById(organizationId).orElseThrow());
        String organizationName = invitedTo.getName();
        String roleName = doctor != null ? "a doctor"
                : invitedTo.getKind() == com.MyChart.organizations.OrganizationKind.PHARMACY && role == OrganizationRole.ADMIN
                ? "the pharmacy manager" : ROLE_NAMES.get(role);
        try {
            email.sendStaffInvitation(to, token, created.getExpiresAt(), organizationName, roleName);
        } catch (MailException failure) {
            transactions.executeWithoutResult(status -> invitations.findById(created.getId()).orElseThrow().revoke(Instant.now()));
            logger.warn("Staff invitation email failed; invitation {} revoked", created.getId());
            throw new ServiceUnavailableException("The invitation email could not be sent. Check the email settings and try again.");
        }
        Instant sent = Instant.now();
        transactions.executeWithoutResult(status -> invitations.findById(created.getId()).orElseThrow().delivered(sent));
        return new PendingInvitation(created.getId(), to, role, sent, created.getExpiresAt(), doctor == null ? null : doctor.displayName().trim());
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public List<PendingInvitation> pending(UUID organizationId) {
        return Objects.requireNonNull(transactions.execute(status -> invitations.findPending(organizationId, Instant.now()).stream()
                .map(i -> new PendingInvitation(i.getId(), i.getEmail(), i.getRole(), i.getDeliveredAt(), i.getExpiresAt(),
                        i.getDisplayName())).toList()));
    }

    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    @Audited(value = AccessAction.ORGANIZATION_STAFF_INVITE, resource = "#invitationId")
    public void revoke(UUID organizationId, UUID invitationId) {
        transactions.executeWithoutResult(status -> invitations.findById(invitationId)
                .filter(i -> i.getOrganization().getId().equals(organizationId))
                .orElseThrow(() -> new ResourceNotFoundException("Invitation not found")).revoke(Instant.now()));
    }

    /** Anyone with the link and the invited email address. Refuses for any problem with the same answer. */
    public void accept(AcceptInvitationRequest request) {
        String to = EmailAddresses.normalize(request.email());
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken) && !authentication.getName().equals(to)) {
            throw new AccessDeniedException("Sign out before accepting an invitation for a different account");
        }
        UUID organizationId = transactions.execute(status -> {
            OrganizationInvitation invitation = invitations.lockByTokenHash(InvitationTokens.hash(request.token()))
                    .orElseThrow(StaffInvitationService::invalid);
            Instant now = Instant.now();
            if (!invitation.open(now) || !invitation.getEmail().equals(to)
                    || invitation.getOrganization().getStatus() != FacilityStatus.ACTIVE) {
                throw invalid();
            }
            Account account = invitation.isDoctor() ? doctorAccount(invitation, to, request.password())
                    : accounts.findByEmail(to).map(existing -> {
                if (!existing.isEnabled() || (existing.getRole() != AccountRole.STAFF && existing.getRole() != AccountRole.PROVIDER)
                        || !hasher.matches(request.password(), existing.getPasswordHash())) {
                    throw new BadRequestException("This invitation cannot be linked with these account details");
                }
                return existing;
            }).orElseGet(() -> accounts.saveAndFlush(new Account(to, hasher.hash(request.password()), AccountRole.STAFF)));
            UUID inviter = invitation.getOrganization().getId();
            OrganizationMember member = members.findByOrganization_IdAndAccount_Id(inviter, account.getId()).orElse(null);
            if (member == null) {
                members.save(new OrganizationMember(invitation.getOrganization(), account, invitation.getRole(), invitation.getInvitedBy()));
            } else if (member.isActive()) {
                throw new ConflictException("You are already a member of this organization");
            } else {
                member.add(invitation.getRole(), invitation.getInvitedBy());
            }
            invitation.use(now);
            return inviter;
        });
        log.security(AccessAction.ORGANIZATION_STAFF_JOIN, AccessOutcome.ALLOWED, to, organizationId);
    }

    /**
     * The doctor's account for a hospital's doctor invitation: a new doctor account, an existing approved doctor, or
     * a doctor whose own application was still waiting, approved now on the hospital's word. They then work at the
     * invited facility.
     */
    private Account doctorAccount(OrganizationInvitation invitation, String to, String password) {
        Account account = accounts.findByEmail(to).map(existing -> {
            if (existing.getRole() != AccountRole.PROVIDER || !hasher.matches(password, existing.getPasswordHash())) {
                throw new BadRequestException("This invitation cannot be linked with these account details");
            }
            return existing;
        }).orElseGet(() -> accounts.saveAndFlush(new Account(to, hasher.hash(password), AccountRole.PROVIDER)));
        Provider provider = providers.findByAccount_Email(to).orElse(null);
        if (provider == null) {
            Account inviter = accounts.findById(invitation.getInvitedBy()).orElse(null);
            applications.findByAccount_Id(account.getId()).ifPresent(pending -> {
                if (pending.getStatus() == com.MyChart.models.ProviderApplicationStatus.PENDING) {
                    pending.review(com.MyChart.models.ProviderApplicationStatus.APPROVED, inviter, null);
                }
            });
            provider = new Provider();
            provider.setDisplayName(invitation.getDisplayName());
            provider.setAccount(account);
            provider = providers.saveAndFlush(provider);
            account.enable();
            log.security(AccessAction.PROVIDER_APPLICATION_APPROVED_BY_HOSPITAL, AccessOutcome.ALLOWED, to, invitation.getOrganization().getId());
        } else if (!account.isEnabled()) {
            throw new BadRequestException("This doctor account is disabled. Contact MyChart support.");
        }
        var key = new com.MyChart.models.ProviderFacilityAffiliation.Key(provider.getId(), invitation.getFacility().getId());
        if (invitation.getFacility().getStatus() == FacilityStatus.ACTIVE && !affiliations.existsById(key)) {
            affiliations.save(new com.MyChart.models.ProviderFacilityAffiliation(provider.getId(), invitation.getFacility().getId()));
        }
        return account;
    }

    private static BadRequestException invalid() {
        return new BadRequestException("This invitation is invalid, expired, used or no longer available. Ask for a new one.");
    }
}
