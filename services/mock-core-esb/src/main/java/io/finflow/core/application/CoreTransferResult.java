package io.finflow.core.application;

import io.finflow.core.domain.CoreLedgerEntry;
import io.finflow.core.domain.LedgerStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record CoreTransferResult(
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
    public static CoreTransferResult from(CoreLedgerEntry entry, boolean idempotentReplay) {
        return new CoreTransferResult(
                entry.getCoreTxnId(),
                entry.getExternalRef(),
                entry.getFromAccount(),
                entry.getToAccount(),
                entry.getAmount(),
                entry.getCurrency(),
                entry.getStatus(),
                entry.getCreatedAt(),
                idempotentReplay
        );
    }
}
