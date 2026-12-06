package io.finflow.payment.api;

import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record TransferResponse(
        String transferId,
        TransferStatus status,
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        BigDecimal fee,
        String currency,
        String coreTxnId,
        String failCode,
        int checkAttempts,
        Instant createdAt,
        Instant updatedAt
) {
    public static TransferResponse from(Transfer transfer) {
        return new TransferResponse(
                transfer.getId(),
                transfer.getStatus(),
                transfer.getFromAccount(),
                transfer.getToAccount(),
                transfer.getAmount(),
                transfer.getFee(),
                transfer.getCurrency(),
                transfer.getCoreTxnId(),
                transfer.getFailCode(),
                transfer.getCheckAttempts(),
                transfer.getCreatedAt(),
                transfer.getUpdatedAt()
        );
    }
}
