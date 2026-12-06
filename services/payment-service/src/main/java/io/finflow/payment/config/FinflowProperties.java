package io.finflow.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.List;

@ConfigurationProperties(prefix = "finflow")
public record FinflowProperties(
        CoreProperties core,
        RedisProperties redis,
        ResilienceProperties resilience,
        ReconcilerProperties reconciler,
        MakerCheckerProperties makerChecker
) {
    public record CoreProperties(
            String baseUrl,
            int connectTimeoutMs,
            int readTimeoutMs
    ) {
    }

    public record RedisProperties(
            boolean enabled,
            String address,
            long lockWaitSeconds,
            long lockLeaseSeconds
    ) {
    }

    public record ResilienceProperties(
            BulkheadProperties bulkhead,
            CircuitBreakerProperties circuitBreaker
    ) {
    }

    public record BulkheadProperties(
            int maxConcurrentCalls,
            long maxWaitDurationMs
    ) {
    }

    public record CircuitBreakerProperties(
            int slidingWindowSize,
            int minimumNumberOfCalls,
            float failureRateThreshold,
            long waitDurationInOpenStateSeconds,
            int permittedNumberOfCallsInHalfOpenState
    ) {
    }

    public record ReconcilerProperties(
            boolean enabled,
            long pollIntervalMs,
            int batchSize,
            int leaseSeconds,
            int maxAttempts,
            long notFoundGraceSeconds,
            List<Long> backoffSeconds,
            InquiryRetryProperties retry
    ) {
        public long backoffSecondsForAttempt(int attempt) {
            if (backoffSeconds == null || backoffSeconds.isEmpty()) {
                return 5L;
            }
            int idx = Math.min(Math.max(attempt - 1, 0), backoffSeconds.size() - 1);
            return Math.max(0L, backoffSeconds.get(idx));
        }
    }

    public record InquiryRetryProperties(
            int maxAttempts,
            long initialIntervalMs,
            double multiplier,
            double randomizationFactor
    ) {
    }

    public record MakerCheckerProperties(
            boolean enabled,
            BigDecimal thresholdVnd
    ) {
    }
}
