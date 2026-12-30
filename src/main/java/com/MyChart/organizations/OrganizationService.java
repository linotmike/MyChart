package com.MyChart.organizations;

import com.MyChart.dto.FacilityResponse;
import com.MyChart.exceptions.BadRequestException;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Facility;
import com.MyChart.models.FacilityStatus;
import com.MyChart.repositories.AccountRepository;
import com.MyChart.repositories.FacilityRepository;
import com.MyChart.repositories.ProviderRepository;
import com.MyChart.services.ClinicalAccess;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Organizations and their members. Platform administrators create organizations and decide which facilities each
 * one runs. An organization's own administrators manage its members and its facilities' contact details, and
 * nothing outside it.
 */
@Service
public class OrganizationService {
    public record OrganizationRequest(@NotBlank @Size(max = 160) String name, @NotNull OrganizationKind kind) {}

    public record OrganizationSummary(UUID id, String name, OrganizationKind kind, FacilityStatus status,
                                      long facilityCount, long adminCount) {}

    public record OrganizationDetail(UUID id, String name, OrganizationKind kind, FacilityStatus status,
                                     List<FacilityResponse> facilities) {}

    public record Membership(UUID organizationId, String organizationName, OrganizationRole role, OrganizationKind organizationKind) {}

    public record MemberRequest(@NotBlank @Size(max = 254) String email, @NotNull OrganizationRole role) {}

    public record RoleRequest(@NotNull OrganizationRole role) {}

    public record MemberView(UUID id, UUID accountId, String email, String name, AccountRole accountRole,
                             boolean accountEnabled, OrganizationRole role, Instant addedAt) {}

    public record ContactRequest(@Size(max = 80) String subCity, @Size(max = 200) String addressLine,
                                 @Pattern(regexp = "^$|^\\+?[0-9 ()-]{7,30}$") String phone) {}

    public record MoveRequest(@NotNull UUID organizationId) {}

    private com.MyChart.repositories.ProviderRepository providers;
    private com.MyChart.repositories.ProviderFacilityAffiliationRepository affiliations;

    @org.springframework.beans.factory.annotation.Autowired
    void setDoctorRepositories(com.MyChart.repositories.ProviderRepository providers,
                               com.MyChart.repositories.ProviderFacilityAffiliationRepository affiliations) {
        this.providers = providers;
        this.affiliations = affiliations;
    }
    private final OrganizationRepository organizations;
    private final OrganizationMemberRepository members;
    private final FacilityRepository facilities;
    private final AccountRepository accounts;
    private final ProviderRepository providers;
    private final ClinicalAccess access;

    public OrganizationService(OrganizationRepository organizations, OrganizationMemberRepository members,
                               FacilityRepository facilities, AccountRepository accounts,
                               ProviderRepository providers, ClinicalAccess access) {
        this.organizations = organizations;
        this.members = members;
        this.facilities = facilities;
        this.accounts = accounts;
        this.providers = providers;
        this.access = access;
    }

    // Platform administrators.

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public List<OrganizationSummary> list() {
        return organizations.findAllByOrderByNameAsc().stream().map(this::summary).toList();
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.ORGANIZATION_CREATE, resource = "#result?.id()")
    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public OrganizationSummary create(OrganizationRequest request) {
        return summary(organizations.save(new Organization(request.name().trim(), request.kind())));
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.ORGANIZATION_UPDATE, resource = "#id")
    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public OrganizationSummary update(UUID id, OrganizationRequest request) {
        Organization organization = find(id);
        organization.setName(request.name().trim());
        organization.setKind(request.kind());
        return summary(organization);
    }

    /** A suspended organization's administrators lose their powers; its facilities keep their own status. */
    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.ORGANIZATION_STATUS_UPDATE, resource = "#id")
    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public OrganizationSummary setStatus(UUID id, FacilityStatus status) {
        Organization organization = find(id);
        organization.setStatus(status);
        return summary(organization);
    }

    /** Moving a facility changes who administers it. */
    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.FACILITY_MOVE, resource = "#facilityId")
    @Transactional
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public FacilityResponse moveFacility(UUID facilityId, UUID organizationId) {
        Facility facility = facilities.findById(facilityId)
                .orElseThrow(() -> new ResourceNotFoundException("Facility not found"));
        facility.setOrganization(organizations.findById(organizationId)
                .orElseThrow(() -> new BadRequestException("Organization not found")));
        return FacilityResponse.from(facility);
    }

    // Any doctor or staff member: the organizations they belong to.

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public List<Membership> mine() {
        Account account = access.currentAccount();
        if (account.getRole() != AccountRole.PROVIDER && account.getRole() != AccountRole.STAFF) return List.of();
        return members.activeFor(account.getId()).stream()
                .map(member -> new Membership(member.getOrganization().getId(), member.getOrganization().getName(),
                        member.getRole(), member.getOrganization().getKind()))
                .toList();
    }

    // The organization's administrators (and platform administrators).

    @Transactional(readOnly = true)
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public OrganizationDetail detail(UUID organizationId) {
        Organization organization = find(organizationId);
        return new OrganizationDetail(organization.getId(), organization.getName(), organization.getKind(),
                organization.getStatus(), facilities.findByOrganization_IdOrderByNameAsc(organizationId).stream()
                .map(FacilityResponse::from).toList());
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public List<MemberView> members(UUID organizationId) {
        find(organizationId);
        return members.activeIn(organizationId).stream().map(this::view).toList();
    }

    /** Only existing doctor or staff accounts can be added; anyone else is invited first. */
    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.ORGANIZATION_MEMBER_ADD, resource = "#result?.id()")
    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public MemberView addMember(UUID organizationId, MemberRequest request) {
        Organization organization = locked(organizationId);
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        Account account = accounts.findByEmail(email)
                .filter(found -> found.getRole() == AccountRole.PROVIDER || found.getRole() == AccountRole.STAFF)
                .orElseThrow(() -> new BadRequestException(
                        "Only someone with a MyChart doctor or staff account can be added. Invite them first."));
        UUID by = access.currentAccount().getId();
        OrganizationMember member = members.findByOrganization_IdAndAccount_Id(organizationId, account.getId())
                .map(existing -> {
                    if (existing.isActive()) throw new ConflictException("Already a member of this organization");
                    existing.add(request.role(), by);
                    return existing;
                })
                .orElseGet(() -> members.save(new OrganizationMember(organization, account, request.role(), by)));
        return view(member);
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.ORGANIZATION_MEMBER_ROLE, resource = "#memberId")
    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public MemberView changeRole(UUID organizationId, UUID memberId, OrganizationRole role) {
        locked(organizationId);
        OrganizationMember member = activeMember(organizationId, memberId);
        notYourself(member, "You can't change your own role. Ask another administrator.");
        if (member.getAccount().getRole() == AccountRole.PROVIDER && role != OrganizationRole.CLINICIAN && role != OrganizationRole.ADMIN) {
            throw new BadRequestException("A doctor is a doctor here, or a doctor and an administrator.");
        }
        if (member.getRole() == OrganizationRole.ADMIN && role != OrganizationRole.ADMIN) keepAnAdministrator(organizationId);
        member.setRole(role);
        return view(member);
    }

    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.ORGANIZATION_MEMBER_REMOVE, resource = "#memberId")
    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public void removeMember(UUID organizationId, UUID memberId) {
        locked(organizationId);
        OrganizationMember member = activeMember(organizationId, memberId);
        notYourself(member, "You can't remove yourself. Ask another administrator.");
        if (member.getRole() == OrganizationRole.ADMIN) keepAnAdministrator(organizationId);
        member.remove(access.currentAccount().getId());
        // A doctor removed from the hospital stops working at its facilities; their patients stay with them.
        if (member.getAccount().getRole() == AccountRole.PROVIDER) {
            providers.findByAccount_Email(member.getAccount().getEmail()).ifPresent(doctor -> {
                for (Facility facility : facilities.findByOrganization_IdOrderByNameAsc(organizationId)) {
                    var key = new com.MyChart.models.ProviderFacilityAffiliation.Key(doctor.getId(), facility.getId());
                    if (affiliations.existsById(key)) affiliations.deleteById(key);
                }
            });
        }
    }

    /**
     * Administrators keep their facilities' contact details current. Name, type, license and status are verified
     * by the platform and stay with platform administrators.
     */
    @com.MyChart.audit.Audited(value = com.MyChart.models.AccessAction.FACILITY_CONTACT_UPDATE, resource = "#facilityId")
    @Transactional
    @PreAuthorize("@organizationAccess.canAdminister(#organizationId)")
    public FacilityResponse updateContact(UUID organizationId, UUID facilityId, ContactRequest request) {
        Facility facility = facilities.findById(facilityId)
                .filter(found -> organizationId.equals(found.getOrganizationId()))
                .orElseThrow(() -> new ResourceNotFoundException("Facility not found"));
        facility.setSubCity(optional(request.subCity()));
        facility.setAddressLine(optional(request.addressLine()));
        facility.setPhone(optional(request.phone()));
        return FacilityResponse.from(facility);
    }

    /** Administrators manage everyone else; their own membership is changed by another administrator. */
    private void notYourself(OrganizationMember member, String message) {
        if (member.getAccount().getId().equals(access.currentAccount().getId())) throw new ConflictException(message);
    }

    private void keepAnAdministrator(UUID organizationId) {
        if (members.countByOrganization_IdAndActiveTrueAndRole(organizationId, OrganizationRole.ADMIN) <= 1) {
            throw new ConflictException("An organization needs at least one administrator. Make someone else an administrator first.");
        }
    }

    private OrganizationMember activeMember(UUID organizationId, UUID memberId) {
        return members.findByIdAndOrganization_Id(memberId, organizationId).filter(OrganizationMember::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Member not found"));
    }

    private Organization find(UUID id) {
        return organizations.findById(id).orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
    }

    private Organization locked(UUID id) {
        return organizations.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
    }

    private OrganizationSummary summary(Organization organization) {
        UUID id = organization.getId();
        return new OrganizationSummary(id, organization.getName(), organization.getKind(), organization.getStatus(),
                id == null ? 0 : facilities.countByOrganization_Id(id),
                id == null ? 0 : members.countByOrganization_IdAndActiveTrueAndRole(id, OrganizationRole.ADMIN));
    }

    private MemberView view(OrganizationMember member) {
        Account account = member.getAccount();
        String name = account.getRole() == AccountRole.PROVIDER
                ? providers.findByAccount_Email(account.getEmail()).map(p -> p.getDisplayName()).orElse(null)
                : null;
        return new MemberView(member.getId(), account.getId(), account.getEmail(), name, account.getRole(),
                account.isEnabled(), member.getRole(), member.getAddedAt());
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
