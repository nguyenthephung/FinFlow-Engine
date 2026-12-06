package io.finflow.core.api;

import io.finflow.core.domain.CoreLedgerEntry;

import java.math.BigDecimal;
import java.time.Instant;

public record CoreStatementEntryResponse(
        String externalRef,
        String coreTxnId,
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        String currency,
        String status,
        Instant createdAt
) {
    public static CoreStatementEntryResponse from(CoreLedgerEntry entry) {
        return new CoreStatementEntryResponse(
                entry.getExternalRef(),
                entry.getCoreTxnId(),
                entry.getFromAccount(),
                entry.getToAccount(),
                entry.getAmount(),
                entry.getCurrency(),
                entry.getStatus().name(),
                entry.getCreatedAt()
        );
    }
}
