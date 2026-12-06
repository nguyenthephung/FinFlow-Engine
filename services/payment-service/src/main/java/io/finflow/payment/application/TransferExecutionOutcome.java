package io.finflow.payment.application;

public record TransferExecutionOutcome(
        int httpStatus,
        String responseBodyJson,
        boolean idempotentReplayed,
        Integer retryAfterSeconds,
        String transferId
) {
    public boolean isProblemJson() {
        return httpStatus >= 400;
    }
}
