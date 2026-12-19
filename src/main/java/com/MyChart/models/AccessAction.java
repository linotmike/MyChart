package com.MyChart.models;

/** What was done to patient data. Stored as text in the access log, so only append new values. */
public enum AccessAction {
    PATIENT_LIST,
    PATIENT_VIEW,
    PATIENT_CREATE,
    PATIENT_INVITE,
    ENCOUNTER_LIST,
    ENCOUNTER_VIEW,
    ENCOUNTER_CREATE,
    APPOINTMENT_LIST,
    APPOINTMENT_BOOK,
    APPOINTMENT_CANCEL,
    APPOINTMENT_RESCHEDULE,
    PROVIDER_SCHEDULE_VIEW,
    CARE_TEAM_VIEW,
    SHARE_GRANT,
    SHARE_REVOKE,
    STAFF_ASSIGN,
    STAFF_UNASSIGN,
    PATIENT_IDENTIFIERS_UPDATE
}
