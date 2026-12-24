package com.MyChart.services;

import com.MyChart.models.Bill;
import com.MyChart.models.Facility;
import com.MyChart.models.FacilityStatus;
import com.MyChart.organizations.OrganizationMemberRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class BillingAccess {
    private final ClinicalAccess clinical;
    private final OrganizationMemberRepository members;

    public BillingAccess(ClinicalAccess clinical, OrganizationMemberRepository members) {
        this.clinical = clinical;
        this.members = members;
    }

    public boolean canIssueAt(Facility facility) {
        return facility.getStatus() == FacilityStatus.ACTIVE && facility.getOrganizationId() != null
                && members.canBill(facility.getOrganizationId(), clinical.currentAccount().getId());
    }

    public boolean canManage(Bill bill) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken) return false;
        if (!clinical.canBill(bill.getPatient().getId())) return false;
        return bill.getFacility() == null
                ? bill.getIssuedByAccountId().equals(clinical.currentAccount().getId())
                : canIssueAt(bill.getFacility());
    }

    public void requireManage(Bill bill) {
        if (!canManage(bill)) throw new AccessDeniedException("Billing access to this institution is required");
    }
}
