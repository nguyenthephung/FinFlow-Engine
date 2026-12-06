package io.finflow.payment.domain;

public class IdempotencyInProgressException extends PaymentDomainException {
    public IdempotencyInProgressException() {
        super("IDEMPOTENCY_IN_PROGRESS", "A transfer with this Idempotency-Key is currently being processed.");
    }
}
