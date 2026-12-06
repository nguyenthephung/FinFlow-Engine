package io.finflow.audit.domain;

public class AuditStorageException extends RuntimeException {

    private final String code = "AUDIT_STORAGE_ERROR";

    public AuditStorageException(String message, Throwable cause) {
        super(message, cause);
    }

    public AuditStorageException(String message) {
        super(message);
    }

    public String getCode() {
        return code;
    }
}
