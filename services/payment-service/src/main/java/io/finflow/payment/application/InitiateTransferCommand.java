package io.finflow.payment.application;

import java.math.BigDecimal;
import java.util.UUID;

public record InitiateTransferCommand(
        String userId,
        UUID idempotencyKey,
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        String currency,
        String description
) {
}
