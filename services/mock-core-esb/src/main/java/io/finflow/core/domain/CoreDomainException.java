package io.finflow.core.domain;

public class CoreDomainException extends RuntimeException {

    private final String code;

    public CoreDomainException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
