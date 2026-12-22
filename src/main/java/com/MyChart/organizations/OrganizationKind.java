package com.MyChart.organizations;

/** Stored as text, so only append new values. The facility types come first so a facility's type can name its own organization's kind. */
public enum OrganizationKind {
    HOSPITAL,
    CLINIC,
    HEALTH_CENTER,
    LABORATORY,
    PHARMACY,
    DIAGNOSTIC_IMAGING,
    HEALTH_SYSTEM,
    OTHER
}
