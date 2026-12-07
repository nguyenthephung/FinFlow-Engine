package io.finflow.payment.api;

import java.time.Instant;

public record ResilienceStatusResponse(
        CircuitBreakerStatus circuitBreaker,
        BulkheadStatus bulkhead,
        Instant timestamp
) {
    public record CircuitBreakerStatus(
            String name,
            String state,
            float failureRate,
            int bufferedCalls,
            int failedCalls,
            long notPermittedCalls,
            int slidingWindowSize,
            float failureRateThreshold
    ) {
    }

    public record BulkheadStatus(
            String name,
            int availableConcurrentCalls,
            int maxAllowedConcurrentCalls
    ) {
    }
}
