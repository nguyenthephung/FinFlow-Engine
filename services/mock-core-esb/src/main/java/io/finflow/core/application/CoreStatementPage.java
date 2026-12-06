package io.finflow.core.application;

import io.finflow.core.domain.CoreLedgerEntry;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record CoreStatementPage(
        LocalDate statementDate,
        String currency,
        long totalCount,
        BigDecimal totalAmount,
        int page,
        int size,
        boolean hasNext,
        List<CoreLedgerEntry> entries
) {
}
