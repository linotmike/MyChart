package com.MyChart.organizations;

/**
 * A member's role in an organization. Stored as text, so only append new values.
 * ADMIN manages the organization's members and its facilities' contact details, and can do front desk work.
 * FRONT_DESK registers patients at the organization, books them with its doctors, bills them and takes payments at
 * the counter. It never opens clinical records. BILLING manages institutional bills. CLINICIAN is recorded on the
 * staff list; record access is still decided by the care team (see ClinicalAccess), not by these roles.
 */
public enum OrganizationRole {
    ADMIN,
    CLINICIAN,
    FRONT_DESK,
    BILLING,
    /** Pharmacy staff who receive, prepare and dispense electronic prescriptions. Never opens clinical records. */
    PHARMACIST
}
