package io.finflow.payment.api;

import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record ManualReviewItemResponse(
        String transferId,
        String userId,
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
    public static ManualReviewItemResponse from(Transfer transfer) {
        return new ManualReviewItemResponse(
                transfer.getId(),
                transfer.getUserId(),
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
