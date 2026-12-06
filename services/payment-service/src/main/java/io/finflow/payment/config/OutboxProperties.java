package io.finflow.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "finflow.outbox")
public record OutboxProperties(
        boolean enabled,
        long pollIntervalMs,
        int batchSize,
        int leaseSeconds,
        long sendTimeoutMs
) {
    public OutboxProperties {
        if (pollIntervalMs <= 0) {
            pollIntervalMs = 500L;
        }
        if (batchSize <= 0) {
            batchSize = 50;
        }
        if (leaseSeconds <= 0) {
            leaseSeconds = 30;
        }
        if (sendTimeoutMs <= 0) {
            sendTimeoutMs = 5000L;
        }
    }
}
