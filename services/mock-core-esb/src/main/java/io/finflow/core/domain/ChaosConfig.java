package io.finflow.core.domain;

import java.time.Instant;
import java.util.Objects;

public record ChaosConfig(
        ChaosMode mode,
        int delayMs,
        Instant updatedAt
) {
    public ChaosConfig {
        Objects.requireNonNull(mode, "mode must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (delayMs < 0 || delayMs > 60_000) {
            throw new IllegalArgumentException("delayMs must be between 0 and 60000");
        }
    }

    public static ChaosConfig normal() {
        return new ChaosConfig(ChaosMode.NORMAL, 0, Instant.now());
    }
}
