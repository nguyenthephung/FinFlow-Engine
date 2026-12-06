package io.finflow.core.api;

import io.finflow.core.domain.CoreLedgerEntry;
import io.finflow.core.domain.LedgerStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record CoreTransferInquiryResponse(
        String coreTxnId,
        String externalRef,
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        String currency,
        LedgerStatus status,
        Instant processedAt
) {
    public static CoreTransferInquiryResponse from(CoreLedgerEntry entry) {
        return new CoreTransferInquiryResponse(
                entry.getCoreTxnId(),
                entry.getExternalRef(),
                entry.getFromAccount(),
                entry.getToAccount(),
                entry.getAmount(),
                entry.getCurrency(),
                entry.getStatus(),
                entry.getCreatedAt()
        );
    }
}
