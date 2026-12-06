package io.finflow.payment.domain;

public class IdempotencyKeyReusedException extends PaymentDomainException {
    public IdempotencyKeyReusedException() {
        super("IDEMPOTENCY_KEY_REUSED", "Idempotency-Key was already used for a different transfer request.");
    }
}
