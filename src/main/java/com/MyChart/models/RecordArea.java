package com.MyChart.models;

/** A kind of record whose holder a hybrid facility chooses. Stored as text, so only append new values. */
public enum RecordArea {
    PROBLEMS("health issues", "Condition"),
    ALLERGIES("allergies", "AllergyIntolerance"),
    MEDICATIONS("medications", "MedicationRequest"),
    VISITS("visit summaries", "Encounter"),
    APPOINTMENTS("appointments", "Appointment"),
    RESULTS("test results", "DiagnosticReport");

    private final String label;
    private final String fhirType;

    RecordArea(String label, String fhirType) {
        this.label = label;
        this.fhirType = fhirType;
    }

    public String label() { return label; }

    public String fhirType() { return fhirType; }
}
