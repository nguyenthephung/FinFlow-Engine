package io.finflow.payment.application;

import io.finflow.payment.config.FinflowProperties;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.CoreTimeoutException;
import io.finflow.payment.domain.CoreTxnNotFoundException;
import io.finflow.payment.domain.CoreUnavailableException;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.CoreBankingClient;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Orchestrates the Reconciler Worker cycle using Claim-and-Release (NEVER @Transactional):
 * 1. TX-Claim: FOR UPDATE SKIP LOCKED + lease extension (commits immediately)
 * 2. Core Inquiry: GET /core/transfers?ref={transferId} with Resilience4j Retry (outside DB TX)
 * 3. TX-Finalize: conditional state update + idempotency sync (for PROCESSING) + outbox events
 */
@Service
public class ReconcilerService {

    private static final Logger log = LoggerFactory.getLogger(ReconcilerService.class);

    private final ReconcilerTxService reconcilerTxService;
    private final CoreBankingClient coreBankingClient;
    private final FinflowProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;
    private final Counter cyclesCounter;

    @Autowired
    public ReconcilerService(
            ReconcilerTxService reconcilerTxService,
            CoreBankingClient coreBankingClient,
            FinflowProperties properties,
            MeterRegistry meterRegistry
    ) {
        this(reconcilerTxService, coreBankingClient, properties, meterRegistry, Clock.systemUTC());
    }

    ReconcilerService(
            ReconcilerTxService reconcilerTxService,
            CoreBankingClient coreBankingClient,
            FinflowProperties properties,
            MeterRegistry meterRegistry,
            Clock clock
    ) {
        this.reconcilerTxService = reconcilerTxService;
        this.coreBankingClient = coreBankingClient;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        this.cyclesCounter = Counter.builder("finflow.reconciler.cycles.total")
                .description("Total number of reconciler worker polling cycles executed")
                .register(meterRegistry);
    }

    public ReconcilerRunSummary runOnce() {
        boolean generatedTrace = ensureTraceContext();
        Timer.Sample cycleSample = Timer.start(meterRegistry);
        cyclesCounter.increment();
        try {
            FinflowProperties.ReconcilerProperties cfg = properties.reconciler();
            List<Transfer> claimed = reconcilerTxService.claimDueTransfers(cfg.batchSize(), cfg.leaseSeconds());
            if (!claimed.isEmpty()) {
                log.info("Reconciler claimed count={} batchSize={}", claimed.size(), cfg.batchSize());
            }

            int resolvedSuccess = 0;
            int resolvedFailed = 0;
            int rescheduled = 0;
            int escalatedManualReview = 0;
            int skippedConcurrent = 0;

            for (Transfer transfer : claimed) {
                try {
                    ReconciliationDecision decision = inquireAndDecide(transfer, cfg);
                    ReconciliationOutcome outcome = reconcilerTxService.applyReconciliationOutcome(transfer, decision);
                    recordOutcomeMetric(outcome);

                    switch (outcome) {
                        case SUCCESS -> {
                            resolvedSuccess++;
                            log.info(
                                    "Reconciler resolved transferId={} from={} to={} coreTxnId={} attempts={}",
                                    transfer.getId(),
                                    transfer.getStatus(),
                                    decision.targetStatus(),
                                    decision.coreTxnId(),
                                    decision.newCheckAttempts()
                            );
                        }
                        case FAILED -> {
                            resolvedFailed++;
                            log.info(
                                    "Reconciler resolved transferId={} from={} to={} coreTxnId={} attempts={}",
                                    transfer.getId(),
                                    transfer.getStatus(),
                                    decision.targetStatus(),
                                    decision.coreTxnId(),
                                    decision.newCheckAttempts()
                            );
                        }
                        case RESCHEDULED -> rescheduled++;
                        case MANUAL_REVIEW -> {
                            escalatedManualReview++;
                            log.warn(
                                    "Reconciler escalated transferId={} to MANUAL_REVIEW attempts={} lastError={}",
                                    transfer.getId(),
                                    decision.newCheckAttempts(),
                                    decision.lastError()
                            );
                        }
                        case SKIPPED_CONCURRENT -> skippedConcurrent++;
                    }
                } catch (RuntimeException ex) {
                    log.error(
                            "Reconciler failed to process claimed transferId={} — continuing batch",
                            transfer.getId(),
                            ex
                    );
                }
            }

            return new ReconcilerRunSummary(
                    claimed.size(),
                    resolvedSuccess,
                    resolvedFailed,
                    rescheduled,
                    escalatedManualReview,
                    skippedConcurrent
            );
        } finally {
            cycleSample.stop(Timer.builder("finflow.reconciler.cycle.duration")
                    .description("Duration of a single reconciler worker cycle")
                    .register(meterRegistry));
            if (generatedTrace) {
                MDC.remove(TraceContextFilter.MDC_TRACE_ID);
                MDC.remove(TraceContextFilter.MDC_TRACEPARENT);
            }
        }
    }

    private ReconciliationDecision inquireAndDecide(
            Transfer transfer,
            FinflowProperties.ReconcilerProperties cfg
    ) {
        Instant now = clock.instant();
        int nextAttempt = transfer.getCheckAttempts() + 1;

        try {
            CoreBankingClient.CoreInquiryResponse response = coreBankingClient.inquireTransfer(transfer.getId());
            if ("POSTED".equalsIgnoreCase(response.status())) {
                return new ReconciliationDecision(
                        TransferStatus.SUCCESS,
                        response.coreTxnId(),
                        null,
                        nextAttempt,
                        null,
                        ReconciliationOutcome.SUCCESS,
                        null
                );
            }
            if ("REVERSED".equalsIgnoreCase(response.status())) {
                return new ReconciliationDecision(
                        TransferStatus.FAILED,
                        response.coreTxnId(),
                        "CORE_TXN_REVERSED",
                        nextAttempt,
                        null,
                        ReconciliationOutcome.FAILED,
                        null
                );
            }
            return rescheduleOrEscalate(
                    transfer, cfg, now, nextAttempt, "Unexpected core inquiry status: " + response.status()
            );
        } catch (CoreTxnNotFoundException ex) {
            Instant graceDeadline = transfer.getCreatedAt().plusSeconds(cfg.notFoundGraceSeconds());
            if (now.isBefore(graceDeadline)) {
                return rescheduleOrEscalate(
                        transfer,
                        cfg,
                        now,
                        nextAttempt,
                        "Core returned 404 within grace window (" + cfg.notFoundGraceSeconds() + "s)"
                );
            }
            String failCode = transfer.getStatus() == TransferStatus.PROCESSING
                    ? "CRASH_RECOVERY_NOT_FOUND"
                    : "CORE_TXN_NOT_FOUND";
            return new ReconciliationDecision(
                    TransferStatus.FAILED,
                    null,
                    failCode,
                    nextAttempt,
                    null,
                    ReconciliationOutcome.FAILED,
                    null
            );
        } catch (CoreUnavailableException | CoreTimeoutException ex) {
            return rescheduleOrEscalate(transfer, cfg, now, nextAttempt, ex.getMessage());
        }
    }

    private ReconciliationDecision rescheduleOrEscalate(
            Transfer transfer,
            FinflowProperties.ReconcilerProperties cfg,
            Instant now,
            int nextAttempt,
            String lastError
    ) {
        if (nextAttempt >= cfg.maxAttempts() && transfer.getStatus() == TransferStatus.PENDING_VERIFY) {
            return new ReconciliationDecision(
                    TransferStatus.MANUAL_REVIEW,
                    null,
                    "RECON_MAX_ATTEMPTS_EXCEEDED",
                    nextAttempt,
                    null,
                    ReconciliationOutcome.MANUAL_REVIEW,
                    lastError
            );
        }

        long backoffSeconds = cfg.backoffSecondsForAttempt(nextAttempt);
        return new ReconciliationDecision(
                TransferStatus.PENDING_VERIFY,
                null,
                null,
                nextAttempt,
                now.plusSeconds(backoffSeconds),
                ReconciliationOutcome.RESCHEDULED,
                lastError
        );
    }

    private void recordOutcomeMetric(ReconciliationOutcome outcome) {
        Counter.builder("finflow.reconciler.resolved.total")
                .description("Total reconciler outcomes by type")
                .tag("outcome", outcome.name())
                .register(meterRegistry)
                .increment();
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
