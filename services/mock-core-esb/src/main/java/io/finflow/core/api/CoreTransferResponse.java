package io.finflow.core.api;

import io.finflow.core.application.CoreTransferResult;
import io.finflow.core.domain.LedgerStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record CoreTransferResponse(
        String coreTxnId,
        String externalRef,
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        String currency,
        LedgerStatus status,
        Instant processedAt,
        boolean idempotentReplay
) {
    public static CoreTransferResponse from(CoreTransferResult result) {
        return new CoreTransferResponse(
                result.coreTxnId(),
                result.externalRef(),
                result.fromAccount(),
                result.toAccount(),
                result.amount(),
                result.currency(),
                result.status(),
                result.processedAt(),
                result.idempotentReplay()
        );
    }
}
