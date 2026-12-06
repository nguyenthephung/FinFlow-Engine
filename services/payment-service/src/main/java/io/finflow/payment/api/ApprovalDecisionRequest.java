package io.finflow.payment.api;

import jakarta.validation.constraints.Size;

public record ApprovalDecisionRequest(
        @Size(max = 255, message = "reason must be at most 255 characters")
        String reason
) {
}
