package io.finflow.payment.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

public record EodReconciliationSummary(
        LocalDate reconDate,
        int paymentTransfersChecked,
        int coreEntriesChecked,
        int matchedCount,
        int exceptionsDetected,
        int newExceptionsRecorded,
        Map<String, Integer> breakdown,
        Instant executedAt
) {
}
