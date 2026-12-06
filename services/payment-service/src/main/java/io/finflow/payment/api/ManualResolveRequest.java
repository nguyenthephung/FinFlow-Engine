package io.finflow.payment.api;

import io.finflow.payment.domain.PaymentValidationException;
import io.finflow.payment.domain.TransferStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ManualResolveRequest(
        @NotBlank(message = "resolution is required (SUCCESS or FAILED)")
        String resolution,

        @Size(max = 64, message = "coreTxnId must be at most 64 characters")
        String coreTxnId,

        @NotBlank(message = "reason is required")
        @Size(max = 255, message = "reason must be at most 255 characters")
        String reason
) {
    public TransferStatus parseResolution() {
        if (resolution == null || resolution.isBlank()) {
            throw new PaymentValidationException("resolution is required and must be SUCCESS or FAILED");
        }
        String normalized = resolution.trim().toUpperCase();
        return switch (normalized) {
            case "SUCCESS" -> TransferStatus.SUCCESS;
            case "FAILED" -> TransferStatus.FAILED;
            default -> throw new PaymentValidationException("resolution must be SUCCESS or FAILED");
        };
    }
}
