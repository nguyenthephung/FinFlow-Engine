package io.finflow.core.api;

import io.finflow.core.domain.AccountStatus;
import io.finflow.core.domain.CoreAccount;

import java.math.BigDecimal;
import java.time.Instant;

public record CoreAccountResponse(
        String accountNo,
        String ownerName,
        BigDecimal balance,
        String currency,
        AccountStatus status,
        Instant updatedAt
) {
    public static CoreAccountResponse from(CoreAccount account) {
        return new CoreAccountResponse(
                account.getAccountNo(),
                account.getOwnerName(),
                account.getBalance(),
                account.getCurrency(),
                account.getStatus(),
                account.getUpdatedAt()
        );
    }
}
