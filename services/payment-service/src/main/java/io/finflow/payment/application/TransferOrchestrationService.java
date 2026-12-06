package io.finflow.payment.application;

import io.finflow.payment.config.FinflowProperties;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.ApprovalRequiredException;
import io.finflow.payment.domain.CoreBusinessRejectedException;
import io.finflow.payment.domain.CoreTimeoutException;
import io.finflow.payment.domain.CoreUnavailableException;
import io.finflow.payment.domain.PaymentValidationException;
import io.finflow.payment.domain.RequestHashCalculator;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.AccountLockManager;
import io.finflow.payment.infrastructure.CoreBankingClient;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Orchestrates synchronous money transfers WITHOUT holding a DB transaction across the Core HTTP call:
 * Step 0: Redisson lock (fail-open)
 * Step 1: TX1 (idempotency + transfer PROCESSING + outbox INITIATED)
 * Step 2: RestClient -> mock-core-esb (Bulkhead -> CircuitBreaker, NO Retry)
 * Step 3: TX2 (conditional state update + idempotency COMPLETED + transfer/audit outbox)
 */
@Service
public class TransferOrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(TransferOrchestrationService.class);
    private static final String PROBLEM_BASE_URI = "https://finflow.io/problems/";
    private static final String PENDING_VERIFY_MESSAGE =
            "Transfer outcome is being verified with Core Banking. Poll GET /api/v1/transfers/{id} for final status.";

    private final AccountLockManager accountLockManager;
    private final TransferTxService transferTxService;
    private final CoreBankingClient coreBankingClient;
    private final FinflowProperties properties;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final Counter idempotencyReplayedCounter;

    public TransferOrchestrationService(
            AccountLockManager accountLockManager,
            TransferTxService transferTxService,
            CoreBankingClient coreBankingClient,
            FinflowProperties properties,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.accountLockManager = accountLockManager;
        this.transferTxService = transferTxService;
        this.coreBankingClient = coreBankingClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.idempotencyReplayedCounter = Counter.builder("finflow.transfer.idempotency.replayed")
                .description("Number of idempotently replayed transfer responses")
                .register(meterRegistry);
    }

    public TransferExecutionOutcome execute(InitiateTransferCommand cmd) {
        validateCommand(cmd);
        FinflowProperties.MakerCheckerProperties makerChecker = properties.makerChecker();
        if (makerChecker != null
                && makerChecker.enabled()
                && makerChecker.thresholdVnd() != null
                && cmd.amount().compareTo(makerChecker.thresholdVnd()) > 0) {
            throw new ApprovalRequiredException(makerChecker.thresholdVnd());
        }
        return executeInternal(cmd);
    }

    /**
     * Internal entry point for Maker-Checker APPROVED transfers.
     * Bypasses the public 50M threshold gate while preserving the full Phase 1 sync transfer pipeline.
     */
    public TransferExecutionOutcome executeApprovedTransfer(InitiateTransferCommand cmd) {
        validateCommand(cmd);
        return executeInternal(cmd);
    }

    private TransferExecutionOutcome executeInternal(InitiateTransferCommand cmd) {
        String requestHash = RequestHashCalculator.compute(
                cmd.fromAccount(), cmd.toAccount(), cmd.amount(), cmd.currency(), cmd.description()
        );

        long startNanos = System.nanoTime();
        try (AccountLockManager.LockHandle ignoredLock = accountLockManager.acquire(cmd.fromAccount())) {
            // Step 1: TX1
            Tx1Result tx1 = transferTxService.beginTransfer(cmd, requestHash);
            if (tx1.replayed()) {
                idempotencyReplayedCounter.increment();
                return new TransferExecutionOutcome(
                        tx1.replayedStatusCode(),
                        tx1.replayedResponseBody(),
                        true,
                        resolveReplayedRetryAfterSeconds(tx1.replayedStatusCode(), tx1.replayedResponseBody()),
                        extractTransferIdFromJson(tx1.replayedResponseBody())
                );
            }

            Transfer transfer = tx1.transfer();

            // Step 2: Outbound Core Banking call (STRICTLY outside any @Transactional)
            TransferFinalization finalization = callCoreAndMapOutcome(transfer);

            // Step 3: TX2
            transferTxService.finalizeTransfer(transfer, finalization);

            long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            recordTransferMetrics(finalization.targetStatus(), finalization.failCode(), durationMs);
            log.info(
                    "Transfer finalized transferId={} status={} coreTxnId={} failCode={} durationMs={}",
                    transfer.getId(),
                    finalization.targetStatus(),
                    finalization.coreTxnId(),
                    finalization.failCode(),
                    durationMs
            );

            return new TransferExecutionOutcome(
                    finalization.httpStatus(),
                    finalization.responseBodyJson(),
                    false,
                    finalization.retryAfterSeconds(),
                    transfer.getId()
            );
        }
    }

    private TransferFinalization callCoreAndMapOutcome(Transfer transfer) {
        try {
            CoreBankingClient.CorePostResponse coreResponse = coreBankingClient.postTransfer(
                    transfer.getId(),
                    transfer.getFromAccount(),
                    transfer.getToAccount(),
                    transfer.getAmount(),
                    transfer.getCurrency(),
                    transfer.getDescription()
            );
            Instant now = Instant.now();
            String body = serializeTransferSuccessOrPending(
                    transfer, TransferStatus.SUCCESS, coreResponse.coreTxnId(), null, now
            );
            return new TransferFinalization(
                    TransferStatus.SUCCESS, coreResponse.coreTxnId(), null, null, 200, null, body
            );
        } catch (CallNotPermittedException ex) {
            log.warn("Core call rejected by resilience transferId={} reason=CORE_CIRCUIT_OPEN", transfer.getId());
            String body = serializeProblem(
                    503,
                    "CORE_CIRCUIT_OPEN",
                    "Core Banking Circuit Breaker Open",
                    "Core Banking is temporarily protected by circuit breaker; transfer was not sent.",
                    transfer.getId()
            );
            return new TransferFinalization(
                    TransferStatus.FAILED, null, "CORE_CIRCUIT_OPEN", null, 503, 10, body
            );
        } catch (BulkheadFullException ex) {
            log.warn("Core call rejected by resilience transferId={} reason=CORE_BULKHEAD_FULL", transfer.getId());
            String body = serializeProblem(
                    503,
                    "CORE_BULKHEAD_FULL",
                    "Core Banking Bulkhead Full",
                    "Too many concurrent calls to Core Banking; transfer was not sent.",
                    transfer.getId()
            );
            return new TransferFinalization(
                    TransferStatus.FAILED, null, "CORE_BULKHEAD_FULL", null, 503, 5, body
            );
        } catch (CoreUnavailableException ex) {
            log.warn("Core call failed unavailable transferId={} error={}", transfer.getId(), ex.getMessage());
            String body = serializeProblem(
                    503,
                    "CORE_UNAVAILABLE",
                    "Core Banking Unavailable",
                    "Core Banking is currently unavailable; please create a new transfer request later.",
                    transfer.getId()
            );
            return new TransferFinalization(
                    TransferStatus.FAILED, null, "CORE_UNAVAILABLE", null, 503, 10, body
            );
        } catch (CoreBusinessRejectedException ex) {
            log.info("Core rejected transfer business rule transferId={} failCode={}", transfer.getId(), ex.getCode());
            String body = serializeProblem(
                    422,
                    ex.getCode(),
                    "Transfer Rejected by Core Banking",
                    ex.getMessage(),
                    transfer.getId()
            );
            return new TransferFinalization(
                    TransferStatus.FAILED, null, ex.getCode(), null, 422, null, body
            );
        } catch (CoreTimeoutException ex) {
            log.warn("Core call timed out — marking PENDING_VERIFY transferId={} error={}", transfer.getId(), ex.getMessage());
            Instant now = Instant.now();
            String body = serializeTransferSuccessOrPending(
                    transfer, TransferStatus.PENDING_VERIFY, null, PENDING_VERIFY_MESSAGE, now
            );
            return new TransferFinalization(
                    TransferStatus.PENDING_VERIFY, null, null, now.plusSeconds(5), 202, null, body
            );
        }
    }

    private String serializeTransferSuccessOrPending(
            Transfer transfer,
            TransferStatus status,
            String coreTxnId,
            String message,
            Instant updatedAt
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("transferId", transfer.getId());
        body.put("status", status.name());
        body.put("fromAccount", transfer.getFromAccount());
        body.put("toAccount", transfer.getToAccount());
        body.put("amount", transfer.getAmount());
        body.put("fee", transfer.getFee());
        body.put("currency", transfer.getCurrency());
        body.put("coreTxnId", coreTxnId);
        if (message != null) {
            body.put("message", message);
        }
        body.put("createdAt", transfer.getCreatedAt());
        body.put("updatedAt", updatedAt);
        return objectMapper.writeValueAsString(body);
    }

    private String serializeProblem(int status, String code, String title, String detail, String transferId) {
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", PROBLEM_BASE_URI + code.toLowerCase().replace('_', '-'));
        problem.put("title", title);
        problem.put("status", status);
        problem.put("detail", detail);
        problem.put("code", code);
        problem.put("transferId", transferId);
        String traceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
        if (traceId != null && !traceId.isBlank()) {
            problem.put("traceId", traceId);
        }
        return objectMapper.writeValueAsString(problem);
    }

    private void recordTransferMetrics(TransferStatus status, String failCode, long durationMs) {
        Counter.builder("finflow.transfer.total")
                .description("Total finalized transfers by status and fail_code")
                .tag("status", status.name())
                .tag("fail_code", failCode != null ? failCode : "NONE")
                .register(meterRegistry)
                .increment();
        Timer.builder("finflow.transfer.duration")
                .description("End-to-end synchronous transfer execution time")
                .register(meterRegistry)
                .record(durationMs, TimeUnit.MILLISECONDS);
    }

    private Integer resolveReplayedRetryAfterSeconds(int statusCode, String responseBody) {
        if (statusCode != 503) {
            return null;
        }
        if (responseBody != null && responseBody.contains("\"CORE_BULKHEAD_FULL\"")) {
            return 5;
        }
        return 10;
    }

    private String extractTransferIdFromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            return root.hasNonNull("transferId") ? root.get("transferId").asString() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void validateCommand(InitiateTransferCommand cmd) {
        if (cmd.userId() == null || cmd.userId().isBlank() || cmd.userId().length() > 64) {
            throw new PaymentValidationException("Header 'X-User-Id' must be non-blank and at most 64 characters");
        }
        if (Objects.equals(cmd.fromAccount(), cmd.toAccount())) {
            throw new PaymentValidationException("fromAccount and toAccount must be different");
        }
        if (!"VND".equals(cmd.currency())) {
            throw new PaymentValidationException("Unsupported currency; only VND is supported");
        }
    }
}
