package io.finflow.payment.application;

import java.math.BigDecimal;

public record UpdateApprovalCommand(
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        String currency,
        String description
) {
}
