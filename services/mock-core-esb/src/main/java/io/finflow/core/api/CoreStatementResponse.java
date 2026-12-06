package io.finflow.core.api;

import io.finflow.core.application.CoreStatementPage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record CoreStatementResponse(
        LocalDate statementDate,
        String currency,
        long totalCount,
        BigDecimal totalAmount,
        int page,
        int size,
        boolean hasNext,
        List<CoreStatementEntryResponse> entries
) {
    public static CoreStatementResponse from(CoreStatementPage statementPage) {
        return new CoreStatementResponse(
                statementPage.statementDate(),
                statementPage.currency(),
                statementPage.totalCount(),
                statementPage.totalAmount(),
                statementPage.page(),
                statementPage.size(),
                statementPage.hasNext(),
                statementPage.entries().stream()
                        .map(CoreStatementEntryResponse::from)
                        .toList()
        );
    }
}
