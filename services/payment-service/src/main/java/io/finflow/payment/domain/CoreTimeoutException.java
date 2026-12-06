package io.finflow.payment.domain;

/**
 * Timeout or I/O error AFTER sending request to Core Banking. Outcome is uncertain -> PENDING_VERIFY (202).
 * Recorded by CircuitBreaker.
 */
public class CoreTimeoutException extends PaymentDomainException {
    public CoreTimeoutException(String message, Throwable cause) {
        super("CORE_TIMEOUT", message, cause);
    }
}
