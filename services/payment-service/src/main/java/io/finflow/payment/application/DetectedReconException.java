package io.finflow.payment.application;

import io.finflow.payment.domain.ReconExceptionType;

import java.math.BigDecimal;

public record DetectedReconException(
        String transferId,
        ReconExceptionType type,
        String ourStatus,
        String coreStatus,
        BigDecimal ourAmount,
        BigDecimal coreAmount,
        String coreTxnId
) {
}
