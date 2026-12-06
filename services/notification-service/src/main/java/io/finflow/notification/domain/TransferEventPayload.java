package io.finflow.notification.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TransferEventPayload(
        String eventId,
        String eventType,
        Instant occurredAt,
        String traceId,
        String transferId,
        String userId,
        String fromAccountMasked,
        String toAccountMasked,
        BigDecimal amount,
        BigDecimal fee,
        String currency,
        String status,
        String coreTxnId,
        String failCode
) {
}
