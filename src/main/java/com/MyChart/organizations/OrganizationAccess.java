package com.MyChart.organizations;

import com.MyChart.models.AccountRole;
import com.MyChart.services.ClinicalAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Who may manage an organization: platform administrators, and that organization's own active administrators. */
@Service("organizationAccess")
@Transactional(readOnly = true)
public class OrganizationAccess {
    private final ClinicalAccess access;
    private final OrganizationMemberRepository members;

    public OrganizationAccess(ClinicalAccess access, OrganizationMemberRepository members) {
        this.access = access;
        this.members = members;
    }

    public boolean canAdminister(UUID organizationId) {
        var account = access.currentAccount();
        if (account.getRole() == AccountRole.PLATFORM_ADMIN) return true;
        return organizationId != null && members.isActiveAdmin(organizationId, account.getId());
    }
}
