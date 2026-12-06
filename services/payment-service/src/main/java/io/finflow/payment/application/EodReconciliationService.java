package io.finflow.payment.application;

import io.finflow.payment.config.EodReconProperties;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.ReconExceptionType;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.CoreBankingClient;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Orchestrates EOD T+0 Reconciliation between payment_db and mock-core-esb statements (NEVER @Transactional):
 * 1. Fetch paginated statements from GET /core/statements?date=YYYY-MM-DD (OUTSIDE TX, with Retry).
 * 2. TX-Read: Load day's transfers from payment_db + midnight-boundary lookup by externalRef.
 * 3. Compare in-memory and classify all 4 discrepancy types:
 *    MISSING_IN_CORE, MISSING_IN_PAYMENT, AMOUNT_MISMATCH, STATUS_MISMATCH.
 * 4. TX-Write: Idempotent insert into recon_exception (ON CONFLICT DO NOTHING) + audit outbox event.
 */
@Service
public class EodReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(EodReconciliationService.class);

    private final CoreBankingClient coreBankingClient;
    private final EodReconciliationTxService txService;
    private final EodReconProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    @Autowired
    public EodReconciliationService(
            CoreBankingClient coreBankingClient,
            EodReconciliationTxService txService,
            EodReconProperties properties,
            MeterRegistry meterRegistry
    ) {
        this(coreBankingClient, txService, properties, meterRegistry, Clock.systemUTC());
    }

    EodReconciliationService(
            CoreBankingClient coreBankingClient,
            EodReconciliationTxService txService,
            EodReconProperties properties,
            MeterRegistry meterRegistry,
            Clock clock
    ) {
        this.coreBankingClient = coreBankingClient;
        this.txService = txService;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    public EodReconciliationSummary runForDate(LocalDate requestedDate, String operatorId) {
        boolean generatedTrace = ensureTraceContext();
        LocalDate reconDate = requestedDate != null ? requestedDate : LocalDate.now(clock.withZone(ZoneOffset.UTC));
        String effectiveOperator = (operatorId == null || operatorId.isBlank()) ? "MANUAL_TRIGGER" : operatorId.trim();

        try {
            // Step 1: Fetch all Core statements for the date (OUTSIDE DB TX)
            Map<String, CoreBankingClient.CoreStatementEntry> coreByRef = fetchAllCoreStatements(reconDate);

            // Step 2: Short TX-Read of payment_db transfers for the date
            List<Transfer> paymentTransfers = txService.loadTransfersForDate(reconDate);
            Map<String, Transfer> paymentById = new LinkedHashMap<>();
            for (Transfer transfer : paymentTransfers) {
                paymentById.put(transfer.getId(), transfer);
            }

            // Midnight-boundary protection (23:59:59Z -> 00:00:01Z):
            // Check payment_db by ID for any Core externalRef not found in the day's window before flagging MISSING_IN_PAYMENT.
            List<String> missingInDayWindow = coreByRef.keySet().stream()
                    .filter(ref -> !paymentById.containsKey(ref))
                    .toList();
            Map<String, Transfer> boundaryTransfers = missingInDayWindow.isEmpty()
                    ? Map.of()
                    : txService.loadTransfersByIds(missingInDayWindow);

            // Step 3: Compare and classify discrepancies
            List<DetectedReconException> detected = new ArrayList<>();
            Map<ReconExceptionType, Integer> counts = new EnumMap<>(ReconExceptionType.class);
            for (ReconExceptionType type : ReconExceptionType.values()) {
                counts.put(type, 0);
            }

            int matchedCount = 0;

            for (Transfer transfer : paymentTransfers) {
                CoreBankingClient.CoreStatementEntry coreEntry = coreByRef.get(transfer.getId());
                if (coreEntry == null) {
                    if (transfer.getStatus() == TransferStatus.SUCCESS) {
                        addDiscrepancy(detected, counts, new DetectedReconException(
                                transfer.getId(),
                                ReconExceptionType.MISSING_IN_CORE,
                                transfer.getStatus().name(),
                                null,
                                transfer.getAmount(),
                                null,
                                transfer.getCoreTxnId()
                        ));
                    }
                    continue;
                }

                boolean hasDiscrepancy = compareMatchedPair(transfer, coreEntry, detected, counts);
                if (!hasDiscrepancy
                        && transfer.getStatus() == TransferStatus.SUCCESS
                        && "POSTED".equalsIgnoreCase(coreEntry.status())) {
                    matchedCount++;
                }
            }

            for (Map.Entry<String, CoreBankingClient.CoreStatementEntry> entry : coreByRef.entrySet()) {
                String externalRef = entry.getKey();
                if (paymentById.containsKey(externalRef)) {
                    continue;
                }
                CoreBankingClient.CoreStatementEntry coreEntry = entry.getValue();
                Transfer boundaryTransfer = boundaryTransfers.get(externalRef);
                if (boundaryTransfer == null) {
                    if ("POSTED".equalsIgnoreCase(coreEntry.status())) {
                        addDiscrepancy(detected, counts, new DetectedReconException(
                                externalRef,
                                ReconExceptionType.MISSING_IN_PAYMENT,
                                null,
                                coreEntry.status(),
                                null,
                                coreEntry.amount(),
                                coreEntry.coreTxnId()
                        ));
                    }
                } else {
                    boolean hasDiscrepancy = compareMatchedPair(boundaryTransfer, coreEntry, detected, counts);
                    if (!hasDiscrepancy
                            && boundaryTransfer.getStatus() == TransferStatus.SUCCESS
                            && "POSTED".equalsIgnoreCase(coreEntry.status())) {
                        matchedCount++;
                    }
                }
            }

            Map<String, Integer> breakdown = new LinkedHashMap<>();
            for (ReconExceptionType type : ReconExceptionType.values()) {
                breakdown.put(type.name(), counts.get(type));
            }

            Instant executedAt = clock.instant();

            // Step 4: Short TX-Write for recon_exception + audit outbox event
            int newExceptionsRecorded = txService.persistExceptionsAndAudit(
                    reconDate,
                    effectiveOperator,
                    paymentTransfers.size(),
                    coreByRef.size(),
                    matchedCount,
                    detected,
                    breakdown,
                    executedAt
            );

            recordRunMetric("SUCCESS");
            for (Map.Entry<ReconExceptionType, Integer> entry : counts.entrySet()) {
                if (entry.getValue() > 0) {
                    recordExceptionMetric(entry.getKey(), entry.getValue());
                }
            }

            log.info(
                    "EOD reconciliation completed reconDate={} paymentChecked={} coreChecked={} matched={} detected={} newRecorded={} operatorId={}",
                    reconDate,
                    paymentTransfers.size(),
                    coreByRef.size(),
                    matchedCount,
                    detected.size(),
                    newExceptionsRecorded,
                    effectiveOperator
            );

            return new EodReconciliationSummary(
                    reconDate,
                    paymentTransfers.size(),
                    coreByRef.size(),
                    matchedCount,
                    detected.size(),
                    newExceptionsRecorded,
                    breakdown,
                    executedAt
            );
        } catch (RuntimeException ex) {
            recordRunMetric("FAILED");
            log.error("EOD reconciliation failed reconDate={} operatorId={}", reconDate, effectiveOperator, ex);
            throw ex;
        } finally {
            if (generatedTrace) {
                MDC.remove(TraceContextFilter.MDC_TRACE_ID);
                MDC.remove(TraceContextFilter.MDC_TRACEPARENT);
            }
        }
    }

    private Map<String, CoreBankingClient.CoreStatementEntry> fetchAllCoreStatements(LocalDate reconDate) {
        Map<String, CoreBankingClient.CoreStatementEntry> byRef = new LinkedHashMap<>();
        int pageSize = properties.corePageSize();
        int page = 0;
        while (true) {
            CoreBankingClient.CoreStatementPage response = coreBankingClient.fetchStatements(reconDate, page, pageSize);
            if (response.entries() != null) {
                for (CoreBankingClient.CoreStatementEntry entry : response.entries()) {
                    if (entry.externalRef() != null) {
                        byRef.put(entry.externalRef(), entry);
                    }
                }
            }
            if (!response.hasNext()) {
                break;
            }
            page++;
        }
        return byRef;
    }

    private boolean compareMatchedPair(
            Transfer transfer,
            CoreBankingClient.CoreStatementEntry coreEntry,
            List<DetectedReconException> detected,
            Map<ReconExceptionType, Integer> counts
    ) {
        boolean hasDiscrepancy = false;

        if (transfer.getAmount() != null
                && coreEntry.amount() != null
                && transfer.getAmount().compareTo(coreEntry.amount()) != 0) {
            addDiscrepancy(detected, counts, new DetectedReconException(
                    transfer.getId(),
                    ReconExceptionType.AMOUNT_MISMATCH,
                    transfer.getStatus().name(),
                    coreEntry.status(),
                    transfer.getAmount(),
                    coreEntry.amount(),
                    coreEntry.coreTxnId()
            ));
            hasDiscrepancy = true;
        }

        if (isStatusMismatch(transfer.getStatus(), coreEntry.status())) {
            addDiscrepancy(detected, counts, new DetectedReconException(
                    transfer.getId(),
                    ReconExceptionType.STATUS_MISMATCH,
                    transfer.getStatus().name(),
                    coreEntry.status(),
                    transfer.getAmount(),
                    coreEntry.amount(),
                    coreEntry.coreTxnId()
            ));
            hasDiscrepancy = true;
        }

        return hasDiscrepancy;
    }

    private boolean isStatusMismatch(TransferStatus paymentStatus, String coreStatus) {
        if (paymentStatus == null || coreStatus == null) {
            return false;
        }
        boolean corePosted = "POSTED".equalsIgnoreCase(coreStatus);
        boolean coreReversed = "REVERSED".equalsIgnoreCase(coreStatus);

        if (corePosted && (paymentStatus == TransferStatus.FAILED
                || paymentStatus == TransferStatus.PENDING_VERIFY
                || paymentStatus == TransferStatus.PROCESSING
                || paymentStatus == TransferStatus.MANUAL_REVIEW)) {
            return true;
        }
        return coreReversed && paymentStatus == TransferStatus.SUCCESS;
    }

    private void addDiscrepancy(
            List<DetectedReconException> detected,
            Map<ReconExceptionType, Integer> counts,
            DetectedReconException discrepancy
    ) {
        detected.add(discrepancy);
        counts.merge(discrepancy.type(), 1, Integer::sum);
    }

    private void recordRunMetric(String outcome) {
        Counter.builder("finflow.recon.eod.runs.total")
                .description("Total EOD reconciliation job executions")
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }

    private void recordExceptionMetric(ReconExceptionType type, int count) {
        Counter.builder("finflow.recon.eod.exceptions.total")
                .description("Total EOD reconciliation discrepancies detected by type")
                .tag("type", type.name())
                .register(meterRegistry)
                .increment(count);
    }

    private boolean ensureTraceContext() {
        String existingTraceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
        if (existingTraceId != null && !existingTraceId.isBlank()) {
            return false;
        }
        TraceContextFilter.TraceContext ctx = TraceContextFilter.newTraceContext();
        MDC.put(TraceContextFilter.MDC_TRACE_ID, ctx.traceId());
        MDC.put(TraceContextFilter.MDC_TRACEPARENT, ctx.traceparent());
        return true;
    }
}
