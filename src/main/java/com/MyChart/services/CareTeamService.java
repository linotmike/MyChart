package com.MyChart.services;

import com.MyChart.audit.Audited;
import com.MyChart.models.AccessAction;
import com.MyChart.dto.AccessContextResponse;
import com.MyChart.dto.ProviderResponse;
import com.MyChart.dto.StaffResponse;
import com.MyChart.exceptions.ConflictException;
import com.MyChart.exceptions.ResourceNotFoundException;
import com.MyChart.models.*;
import com.MyChart.repositories.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class CareTeamService {
    private final ClinicalAccess access;
    private final PatientRepository patients;
    private final ProviderRepository providers;
    private final AccountRepository accounts;
    private final PatientProviderGrantRepository grants;
    private final StaffMembershipRepository memberships;
    private final StaffAssignmentRepository assignments;
    private final InvitationRepository invitations;

    public CareTeamService(ClinicalAccess access, PatientRepository patients, ProviderRepository providers,
            AccountRepository accounts, PatientProviderGrantRepository grants, StaffMembershipRepository memberships,
            StaffAssignmentRepository assignments, InvitationRepository invitations) {
        this.access = access;
        this.patients = patients;
        this.providers = providers;
        this.accounts = accounts;
        this.grants = grants;
        this.memberships = memberships;
        this.assignments = assignments;
        this.invitations = invitations;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('PROVIDER','STAFF','PATIENT')")
    public AccessContextResponse context() {
        Account account = access.currentAccount();
        List<Provider> result;
        if (account.getRole() == AccountRole.PROVIDER) result = List.of(access.currentProvider());
        else if (account.getRole() == AccountRole.STAFF) {
            result = memberships.findByStaff_Id(account.getId()).stream().map(StaffMembership::getProvider)
                    .filter(provider -> access.canManageProvider(provider.getId())).toList();
        } else {
            result = patients.findActedFor(account.getId()).stream().flatMap(patient -> patientProviders(patient).stream())
                    .distinct().toList();
        }
        return new AccessContextResponse(result.stream().map(ProviderResponse::from).toList());
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.CARE_TEAM_VIEW, patient = "#patientId")
    public List<ProviderResponse> providersForPatient(UUID patientId) {
        return patientProviders(requirePatient(patientId)).stream().map(ProviderResponse::from).toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.CARE_TEAM_VIEW, patient = "#patientId")
    public List<ProviderResponse> bookingProvidersForPatient(UUID patientId) {
        return patientProviders(requirePatient(patientId)).stream()
                .filter(provider -> access.canBook(patientId, provider.getId()))
                .map(ProviderResponse::from).toList();
    }

    @PreAuthorize("@clinicalAccess.ownsPatient(#patientId) or @clinicalAccess.isPatientOwner(#patientId)")
    @Audited(value = AccessAction.SHARE_GRANT, patient = "#patientId", resource = "#providerId")
    public void addProvider(UUID patientId, UUID providerId) {
        Patient patient = lockPatient(patientId);
        Provider provider = providers.findById(providerId).filter(this::approved)
                .orElseThrow(() -> new ResourceNotFoundException("Approved provider not found"));
        if (patient.getOwner() != null && patient.getOwner().getId().equals(providerId)
                || grants.existsByPatient_IdAndProvider_Id(patientId, providerId)) {
            throw new ConflictException("Provider already has access");
        }
        grants.saveAndFlush(new PatientProviderGrant(patient, provider));
    }

    @PreAuthorize("@clinicalAccess.ownsPatient(#patientId) or @clinicalAccess.isPatientOwner(#patientId)")
    @Audited(value = AccessAction.SHARE_REVOKE, patient = "#patientId", resource = "#providerId")
    public void removeProvider(UUID patientId, UUID providerId) {
        Patient patient = lockPatient(patientId);
        if (patient.getOwner() != null && patient.getOwner().getId().equals(providerId)) {
            throw new ConflictException("The owning provider cannot be removed");
        }
        if (grants.deleteByPatient_IdAndProvider_Id(patientId, providerId) == 0) {
            throw new ResourceNotFoundException("Provider grant not found");
        }
        assignments.deleteByPatient_IdAndProvider_Id(patientId, providerId);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('PROVIDER')")
    public List<StaffResponse> staff(UUID patientId) {
        Provider provider = access.currentProvider();
        if (patientId != null && !access.providerHasPatient(provider.getId(), requirePatient(patientId))) {
            throw new AccessDeniedException("Access denied");
        }
        return memberships.findByProvider_Id(provider.getId()).stream().map(member ->
                new StaffResponse(member.getStaff().getId(), member.getStaff().getEmail(),
                        patientId != null && assignments.existsByPatient_IdAndProvider_IdAndStaff_Id(
                                patientId, provider.getId(), member.getStaff().getId()))).toList();
    }

    @PreAuthorize("hasRole('PROVIDER') and @clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.STAFF_ASSIGN, patient = "#patientId", resource = "#staffId")
    public void assignStaff(UUID patientId, UUID staffId) {
        Provider provider = lockOwnProvider();
        Patient patient = lockPatient(patientId);
        Account staff = requireStaff(provider, staffId);
        if (!access.providerHasPatient(provider.getId(), patient)) throw new AccessDeniedException("Access denied");
        if (assignments.existsByPatient_IdAndProvider_IdAndStaff_Id(patientId, provider.getId(), staffId)) {
            throw new ConflictException("Staff member is already assigned");
        }
        assignments.saveAndFlush(new StaffAssignment(patient, provider, staff));
    }

    @PreAuthorize("hasRole('PROVIDER') and @clinicalAccess.canReadPatient(#patientId)")
    @Audited(value = AccessAction.STAFF_UNASSIGN, patient = "#patientId", resource = "#staffId")
    public void unassignStaff(UUID patientId, UUID staffId) {
        Provider provider = lockOwnProvider();
        if (assignments.deleteByPatient_IdAndProvider_IdAndStaff_Id(patientId, provider.getId(), staffId) == 0) {
            throw new ResourceNotFoundException("Staff assignment not found");
        }
    }

    @PreAuthorize("hasRole('PROVIDER')")
    public void revokeStaff(UUID staffId) {
        Provider provider = lockOwnProvider();
        Account staff = requireStaff(provider, staffId);
        assignments.deleteByProvider_IdAndStaff_Id(provider.getId(), staffId);
        memberships.deleteByProvider_IdAndStaff_Id(provider.getId(), staffId);
        invitations.findByProvider_IdAndEmailAndUsedAtIsNullAndRevokedAtIsNull(provider.getId(), staff.getEmail())
                .forEach(invitation -> invitation.revoke(Instant.now()));
    }

    private List<Provider> patientProviders(Patient patient) {
        List<Provider> result = new ArrayList<>();
        if (patient.getOwner() != null) result.add(patient.getOwner());
        grants.findByPatient_Id(patient.getId()).forEach(grant -> result.add(grant.getProvider()));
        return result.stream().filter(this::approved).toList();
    }

    private boolean approved(Provider provider) {
        return provider.getAccount() != null && provider.getAccount().isEnabled()
                && provider.getAccount().getRole() == AccountRole.PROVIDER;
    }

    private Patient requirePatient(UUID id) {
        return patients.findById(id).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    private Patient lockPatient(UUID id) {
        return patients.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    private Provider lockOwnProvider() {
        return providers.findByIdForUpdate(access.currentProvider().getId())
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
    }

    private Account requireStaff(Provider provider, UUID staffId) {
        Account staff = accounts.findById(staffId).filter(account -> account.isEnabled()
                && account.getRole() == AccountRole.STAFF)
                .orElseThrow(() -> new ResourceNotFoundException("Staff account not found"));
        if (!memberships.existsByProvider_IdAndStaff_Id(provider.getId(), staffId)) {
            throw new AccessDeniedException("Staff member does not belong to this provider");
        }
        return staff;
    }
}
