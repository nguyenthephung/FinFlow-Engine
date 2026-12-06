package io.finflow.core.api;

import io.finflow.core.domain.ChaosConfig;
import io.finflow.core.domain.ChaosMode;

import java.time.Instant;

public record ChaosConfigResponse(
        ChaosMode mode,
        int delayMs,
        Instant updatedAt
) {
    public static ChaosConfigResponse from(ChaosConfig config) {
        return new ChaosConfigResponse(config.mode(), config.delayMs(), config.updatedAt());
    }
}
