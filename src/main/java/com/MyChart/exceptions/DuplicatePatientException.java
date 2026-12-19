package com.MyChart.exceptions;

/**
 * A patient that may already exist. The response carries a machine-readable {@code code} but never
 * the existing record, which the caller may not be allowed to see.
 */
public class DuplicatePatientException extends RuntimeException {
    public static final String EXISTS = "patient-exists";
    public static final String POSSIBLE_DUPLICATE = "possible-duplicate";
    private final String code;

    public DuplicatePatientException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static DuplicatePatientException nationalIdTaken() {
        return new DuplicatePatientException(EXISTS, "A patient with this national ID is already registered");
    }
}
