package com.MyChart.pharmacy;

import com.MyChart.models.Account;
import com.MyChart.models.AccountRole;
import com.MyChart.organizations.OrganizationRole;
import com.MyChart.services.ClinicalAccess;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Who works at a pharmacy. Pharmacy staff see the prescriptions sent there, never a patient's record. */
@Component("pharmacyAccess")
public class PharmacyAccess {
    private final PharmacyOrderRepository orders;
    private final ClinicalAccess access;

    public PharmacyAccess(PharmacyOrderRepository orders, ClinicalAccess access) {
        this.orders = orders;
        this.access = access;
    }

    /** Pharmacists and the pharmacy's administrators. */
    public boolean worksAt(UUID pharmacyId) {
        return check(pharmacyId, List.of(OrganizationRole.PHARMACIST, OrganizationRole.ADMIN));
    }

    /**
     * Only a pharmacist hands medicine over: the pharmacy's pharmacists and its manager, who is the pharmacist in
     * charge of the store (EFDA licenses a pharmacy with a responsible pharmacist).
     */
    public boolean isPharmacistAt(UUID pharmacyId) {
        return check(pharmacyId, List.of(OrganizationRole.PHARMACIST, OrganizationRole.ADMIN));
    }

    private boolean check(UUID pharmacyId, List<OrganizationRole> roles) {
        Account account = access.currentAccount();
        return pharmacyId != null && (account.getRole() == AccountRole.STAFF || account.getRole() == AccountRole.PROVIDER)
                && orders.worksAt(pharmacyId, account.getId(), roles);
    }
}
