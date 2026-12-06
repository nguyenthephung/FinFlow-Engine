package io.finflow.payment.application;

public record ApprovalExecutionOutcome(
        int httpStatus,
        String responseBodyJson,
        Integer retryAfterSeconds
) {
    public boolean isProblemJson() {
        return httpStatus >= 400;
    }
}
