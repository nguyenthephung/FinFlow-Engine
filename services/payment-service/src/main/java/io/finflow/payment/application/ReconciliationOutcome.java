package io.finflow.payment.application;

public enum ReconciliationOutcome {
    SUCCESS,
    FAILED,
    RESCHEDULED,
    MANUAL_REVIEW,
    SKIPPED_CONCURRENT
}
