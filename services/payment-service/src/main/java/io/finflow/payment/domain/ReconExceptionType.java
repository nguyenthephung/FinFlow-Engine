package io.finflow.payment.domain;

public enum ReconExceptionType {
    MISSING_IN_CORE,
    MISSING_IN_PAYMENT,
    AMOUNT_MISMATCH,
    STATUS_MISMATCH
}
