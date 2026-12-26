package com.MyChart.services;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.models.Patient;
import com.MyChart.models.Provider;
import com.MyChart.repositories.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service("clinicalAccess")
@Transactional(readOnly = true)
public class ClinicalAccess {
    private final AccountRepository accounts;
    private final ProviderRepository providers;
    private final PatientRepository patients;
    private final PatientProviderGrantRepository grants;
    private final StaffMembershipRepository memberships;
    private final StaffAssignmentRepository assignments;
    private final AppointmentRepository appointments;
    private final com.MyChart.frontdesk.PatientRegistrationRepository registrations;

    public ClinicalAccess(AccountRepository accounts, ProviderRepository providers, PatientRepository patients,
                          PatientProviderGrantRepository grants, StaffMembershipRepository memberships,
                          StaffAssignmentRepository assignments, AppointmentRepository appointments,
                          com.MyChart.frontdesk.PatientRegistrationRepository registrations) {
        this.registrations = registrations;
        this.accounts = accounts;
        this.providers = providers;
        this.patients = patients;
        this.grants = grants;
        this.memberships = memberships;
        this.assignments = assignments;
        this.appointments = appointments;
    }

    public Account currentAccount() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("Authentication required");
        }
        Account account = accounts.findByEmail(authentication.getName())
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        if (!account.isEnabled()) throw new AccessDeniedException("Access denied");
        return account;
    }

    public Provider currentProvider() {
        Account account = currentAccount();
        if (account.getRole() != AccountRole.PROVIDER) throw new AccessDeniedException("Access denied");
        return providers.findByAccount_Email(account.getEmail())
                .orElseThrow(() -> new AccessDeniedException("Approved provider required"));
    }

    public boolean canReadPatient(UUID id) {
        Account account = currentAccount();
        return account.getRole() != AccountRole.PLATFORM_ADMIN && patients.existsVisible(id, account.getId());
    }

    public boolean ownsPatient(UUID id) {
        Account account = currentAccount();
        if (account.getRole() != AccountRole.PROVIDER) return false;
        return patients.findById(id).map(patient -> patient.getOwner() != null
                && patient.getOwner().getAccount() != null
                && account.getId().equals(patient.getOwner().getAccount().getId())).orElse(false);
    }

    /** The patient themselves, or the owning provider, may correct the patient's identifiers. */
    public boolean canManageIdentity(UUID id) {
        return canViewAccessLog(id);
    }

    /** The patient themselves, or the owning provider, may see who accessed the record. */
    public boolean canViewAccessLog(UUID id) {
        return currentAccount().getRole() == AccountRole.PATIENT ? isPatientSelf(id) : ownsPatient(id);
    }

    /**
     * The signed-in patient acts for this patient: it is their own record, or they hold active family access to it.
     * Patient actions (refills, payments, booking, messages) use this.
     */
    public boolean isPatientSelf(UUID id) {
        Account account = currentAccount();
        return account.getRole() == AccountRole.PATIENT && patients.existsActedFor(id, account.getId());
    }

    /** Strictly the patient's own account, never a proxy: for decisions only the patient can make about their record. */
    public boolean isPatientOwner(UUID id) {
        Account account = currentAccount();
        return account.getRole() == AccountRole.PATIENT && patients.findById(id).map(patient -> patient.getAccount() != null
                && account.getId().equals(patient.getAccount().getId())).orElse(false);
    }

    /** The patient, or their primary doctor (for example for a child), decides who has family access. */
    public boolean canManageProxies(UUID id) {
        return isPatientOwner(id) || ownsPatient(id);
    }

    public boolean canWriteEncounter(UUID id) {
        return currentAccount().getRole() == AccountRole.PROVIDER && canReadPatient(id);
    }

    public boolean canManageProvider(UUID providerId) {
        Account account = currentAccount();
        var provider = providers.findById(providerId).filter(this::approved);
        if (provider.isEmpty()) return false;
        if (account.getRole() == AccountRole.PROVIDER) {
            return provider.get().getAccount().getId().equals(account.getId());
        }
        return account.getRole() == AccountRole.STAFF
                && memberships.existsByProvider_IdAndStaff_Id(providerId, account.getId());
    }

    public boolean canReadProvider(UUID providerId) {
        Account account = currentAccount();
        if (account.getRole() == AccountRole.PLATFORM_ADMIN) return false;
        if (account.getRole() == AccountRole.PROVIDER) {
            return providers.findById(providerId).filter(this::approved).isPresent();
        }
        if (account.getRole() == AccountRole.STAFF) {
            return canManageProvider(providerId) || registrations.frontDeskForDoctor(providerId, account.getId());
        }
        return patients.findActedFor(account.getId()).stream().anyMatch(patient -> providerHasPatient(providerId, patient));
    }

    public boolean canBook(UUID patientId, UUID providerId) {
        Account account = currentAccount();
        if (frontDeskCanBook(patientId, providerId)) return true;
        var patient = patients.findById(patientId);
        if (patient.isEmpty() || !providerHasPatient(providerId, patient.get())) return false;
        if (account.getRole() == AccountRole.PATIENT) return patients.existsActedFor(patientId, account.getId());
        if (!canManageProvider(providerId)) return false;
        return account.getRole() == AccountRole.PROVIDER
                || assignments.existsByPatient_IdAndProvider_IdAndStaff_Id(patientId, providerId, account.getId());
    }

    public boolean canManageAppointment(UUID patientId, UUID appointmentId) {
        return appointments.findProviderId(appointmentId, patientId)
                .map(providerId -> canBook(patientId, providerId)).orElse(false);
    }

    public boolean providerHasPatient(UUID providerId, Patient patient) {
        if (providers.findById(providerId).filter(this::approved).isEmpty()) return false;
        return patient.getOwner() != null && patient.getOwner().getId().equals(providerId)
                || grants.existsByPatient_IdAndProvider_Id(patient.getId(), providerId);
    }

    /** Who may open a message thread: its patient, or its provider while they still have access to the patient. */
    public boolean canAccessThread(com.MyChart.models.MessageThread thread) {
        Account account = currentAccount();
        if (account.getRole() == AccountRole.PATIENT) {
            return patients.existsActedFor(thread.getPatient().getId(), account.getId());
        }
        return account.getRole() == AccountRole.PROVIDER && thread.getProvider().getAccount() != null
                && account.getId().equals(thread.getProvider().getAccount().getId())
                && providerHasPatient(thread.getProvider().getId(), thread.getPatient());
    }

    /**
     * Doctors and clinic staff who can open the record can bill the patient, and so can the front desk of a hospital
     * where the patient is registered. Patients and administrators cannot. Which bills each may manage is decided by
     * BillingAccess.
     */
    public boolean canBill(UUID patientId) {
        AccountRole role = currentAccount().getRole();
        return (role == AccountRole.PROVIDER || role == AccountRole.STAFF) && (canReadPatient(patientId) || isFrontDeskFor(patientId));
    }

    /**
     * Front desk staff (or an administrator) of a hospital where this patient is registered. This opens the patient's
     * details, appointments and bills at that hospital, never the clinical record.
     */
    public boolean isFrontDeskFor(UUID patientId) {
        Account account = currentAccount();
        return (account.getRole() == AccountRole.PROVIDER || account.getRole() == AccountRole.STAFF)
                && registrations.frontDeskFor(patientId, account.getId());
    }

    /** Front desk staff (or an administrator) of this organization. */
    public boolean isFrontDeskAt(UUID organizationId) {
        Account account = currentAccount();
        return organizationId != null && (account.getRole() == AccountRole.PROVIDER || account.getRole() == AccountRole.STAFF)
                && registrations.frontDeskAt(organizationId, account.getId());
    }

    /** The front desk books a patient registered at its hospital with an approved doctor who works there. */
    public boolean frontDeskCanBook(UUID patientId, UUID providerId) {
        Account account = currentAccount();
        if (account.getRole() != AccountRole.PROVIDER && account.getRole() != AccountRole.STAFF) return false;
        if (providers.findById(providerId).filter(this::approved).isEmpty()) return false;
        return registrations.frontDeskCanBook(patientId, providerId, account.getId());
    }

    private boolean approved(Provider provider) {
        return provider.getAccount() != null && provider.getAccount().isEnabled()
                && provider.getAccount().getRole() == AccountRole.PROVIDER;
    }
}
