package io.finflow.payment.application;

public record ReconcilerRunSummary(
        int claimed,
        int resolvedSuccess,
        int resolvedFailed,
        int rescheduled,
        int escalatedManualReview,
        int skippedConcurrent
) {
}
