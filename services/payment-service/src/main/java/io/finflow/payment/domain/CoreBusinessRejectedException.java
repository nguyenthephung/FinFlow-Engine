package io.finflow.payment.domain;

/**
 * Business rejection from Core Banking (HTTP 404/422). Ignored by Resilience4j CircuitBreaker.
 */
public class CoreBusinessRejectedException extends PaymentDomainException {
    public CoreBusinessRejectedException(String failCode, String message) {
        super(failCode, message);
    }
}
