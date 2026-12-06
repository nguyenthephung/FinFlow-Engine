package io.finflow.payment.domain;

public class PaymentValidationException extends PaymentDomainException {
    public PaymentValidationException(String message) {
        super("VALIDATION_ERROR", message);
    }
}
