package io.finflow.core.domain;

public class CoreValidationException extends CoreDomainException {
    public CoreValidationException(String message) {
        super("VALIDATION_ERROR", message);
    }
}
