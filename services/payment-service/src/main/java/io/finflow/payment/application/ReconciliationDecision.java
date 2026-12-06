package io.finflow.payment.application;

import io.finflow.payment.domain.TransferStatus;

import java.time.Instant;

public record ReconciliationDecision(
        TransferStatus targetStatus,
        String coreTxnId,
        String failCode,
        int newCheckAttempts,
        Instant nextCheckAt,
        ReconciliationOutcome outcome,
        String lastError
) {
}
