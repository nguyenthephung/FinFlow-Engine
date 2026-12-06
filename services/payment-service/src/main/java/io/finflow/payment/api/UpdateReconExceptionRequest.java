package io.finflow.payment.api;

import io.finflow.payment.domain.ReconExceptionStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateReconExceptionRequest(
        @NotNull(message = "status is required")
        ReconExceptionStatus status,

        @Size(max = 255, message = "resolutionNote must be at most 255 characters")
        String resolutionNote
) {
}
