package com.MyChart.connect;

/** A resource MyChart cannot accept. The message goes back to the sending EMR in an OperationOutcome. */
public class FhirImportException extends RuntimeException {
    private final String code;

    public FhirImportException(String message) {
        this("invalid", message);
    }

    public FhirImportException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
