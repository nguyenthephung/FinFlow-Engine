package io.finflow.payment.application;

import io.finflow.payment.domain.TransferStatus;

import java.time.Instant;

public record TransferFinalization(
        TransferStatus targetStatus,
        String coreTxnId,
        String failCode,
        Instant nextCheckAt,
        int httpStatus,
        Integer retryAfterSeconds,
        String responseBodyJson
) {
}
