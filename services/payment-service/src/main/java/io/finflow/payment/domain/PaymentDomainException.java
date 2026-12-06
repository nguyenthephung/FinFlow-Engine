package io.finflow.payment.domain;

public class PaymentDomainException extends RuntimeException {

    private final String code;

    public PaymentDomainException(String code, String message) {
        super(message);
        this.code = code;
    }

    public PaymentDomainException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
