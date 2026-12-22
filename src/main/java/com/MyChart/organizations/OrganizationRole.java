package com.MyChart.organizations;

/**
 * A member's role in an organization. Stored as text, so only append new values.
 * ADMIN manages the organization's members and its facilities' contact details. The other roles are recorded on the
 * staff list; record access is still decided by the care team (see ClinicalAccess), not by these roles.
 */
public enum OrganizationRole {
    ADMIN,
    CLINICIAN,
    FRONT_DESK,
    BILLING
}
