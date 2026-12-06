package io.finflow.core.api;

import io.finflow.core.domain.ChaosMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record ChaosConfigRequest(
        @NotNull(message = "mode is required")
        ChaosMode mode,

        @Min(value = 0, message = "delayMs must be >= 0")
        @Max(value = 60_000, message = "delayMs must be <= 60000")
        Integer delayMs
) {
}
