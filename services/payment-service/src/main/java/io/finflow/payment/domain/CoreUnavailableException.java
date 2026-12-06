package io.finflow.payment.domain;

/**
 * Core Banking explicitly unavailable (HTTP 503 / ConnectException before request sent). Recorded by CircuitBreaker.
 */
public class CoreUnavailableException extends PaymentDomainException {
    public CoreUnavailableException(String message, Throwable cause) {
        super("CORE_UNAVAILABLE", message, cause);
    }
}
