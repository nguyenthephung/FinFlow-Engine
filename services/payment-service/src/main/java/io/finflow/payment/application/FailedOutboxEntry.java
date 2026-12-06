package io.finflow.payment.application;

public record FailedOutboxEntry(
        String id,
        int backoffSeconds,
        String errorMessage
) {
}
