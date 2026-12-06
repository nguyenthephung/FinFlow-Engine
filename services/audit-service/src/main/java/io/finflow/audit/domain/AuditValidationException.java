package io.finflow.audit.domain;

public class AuditValidationException extends RuntimeException {

    private final String code = "VALIDATION_ERROR";

    public AuditValidationException(String message) {
        super(message);
    }

    public String getCode() {
        return code;
    }
}
