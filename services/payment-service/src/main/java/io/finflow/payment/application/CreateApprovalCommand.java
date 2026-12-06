package io.finflow.payment.application;

import java.math.BigDecimal;

public record CreateApprovalCommand(
        String makerId,
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        String currency,
        String description,
        boolean submitImmediately
) {
}
