package io.finflow.core.application;

import java.math.BigDecimal;

public record CoreTransferCommand(
        String externalRef,
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        String currency,
        String description
) {
}
