package io.finflow.payment.application;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.AccountMasker;
import io.finflow.payment.domain.IllegalStateTransitionException;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.IdempotencyKeyRepository;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Short DB transaction boundaries for the Reconciler Worker (TX-Claim and TX-Finalize).
 * NEVER performs outbound HTTP calls or KafkaTemplate.send() inside any @Transactional method.
 */
@Service
public class ReconcilerTxService {

    private static final Logger log = LoggerFactory.getLogger(ReconcilerTxService.class);
    private static final String TOPIC_TRANSFER_EVENTS = "transfer.events";
    private static final String TOPIC_AUDIT_EVENTS = "audit.events";
    private static final String ACTOR_SYSTEM_RECONCILER = "SYSTEM_RECONCILER";
    private static final String PROBLEM_BASE_URI = "https://finflow.io/problems/";
    private static final String PENDING_VERIFY_MESSAGE =
            "Transfer outcome is being verified with Core Banking. Poll GET /api/v1/transfers/{id} for final status.";

    private final TransferRepository transferRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public ReconcilerTxService(
            TransferRepository transferRepository,
            IdempotencyKeyRepository idempotencyKeyRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper
    ) {
        this.transferRepository = transferRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * TX-Claim: Atomically selects due PENDING_VERIFY / stale PROCESSING rows with FOR UPDATE SKIP LOCKED
     * and extends their lease (next_check_at). Commits immediately to release locks and DB connection.
     */
    @Transactional
    public List<Transfer> claimDueTransfers(int batchSize, int leaseSeconds) {
        return transferRepository.claimDueTransfers(batchSize, leaseSeconds);
    }

    /**
     * TX-Finalize: Applies reconciliation decision with canTransitionTo() + optimistic-lock guard,
     * syncs idempotency_key when recovering stale PROCESSING rows, and writes outbox events atomically.
     */
    @Transactional
    public ReconciliationOutcome applyReconciliationOutcome(Transfer claimed, ReconciliationDecision decision) {
        TransferStatus currentStatus = claimed.getStatus();
        TransferStatus targetStatus = decision.targetStatus();
        boolean statusChanged = currentStatus != targetStatus;

        if (statusChanged && !currentStatus.canTransitionTo(targetStatus)) {
            throw new IllegalStateTransitionException(currentStatus, targetStatus);
        }

        int updated = transferRepository.reconcileTransition(
                claimed.getId(),
                currentStatus.name(),
                claimed.getVersion(),
                targetStatus.name(),
                decision.coreTxnId(),
                decision.failCode(),
                decision.newCheckAttempts(),
                decision.nextCheckAt()
        );
        if (updated == 0) {
            log.warn(
                    "Reconciler skipped concurrent update transferId={} expectedStatus={} expectedVersion={}",
                    claimed.getId(),
                    currentStatus,
                    claimed.getVersion()
            );
            return ReconciliationOutcome.SKIPPED_CONCURRENT;
        }

        Instant now = Instant.now();
        String traceId = currentTraceId();

        if (currentStatus == TransferStatus.PROCESSING
                || (currentStatus == TransferStatus.PENDING_VERIFY && targetStatus == TransferStatus.SUCCESS)) {
            syncIdempotencyKey(claimed, decision, now, traceId);
        }

        if (statusChanged) {
            String transferEventType = mapTransferEventType(targetStatus);
            String auditAction = targetStatus == TransferStatus.MANUAL_REVIEW
                    ? "TRANSFER_ESCALATED_MANUAL_REVIEW"
                    : "TRANSFER_RECONCILED";

            outboxEventRepository.save(buildTransferOutboxEvent(
                    claimed,
                    transferEventType,
                    targetStatus,
                    decision.coreTxnId(),
                    decision.failCode(),
                    traceId,
                    now
            ));
            outboxEventRepository.save(buildAuditOutboxEvent(
                    claimed,
                    currentStatus,
                    targetStatus,
                    auditAction,
                    decision.coreTxnId(),
                    decision.failCode(),
                    traceId,
                    now
            ));
        }

        return decision.outcome();
    }

    private void syncIdempotencyKey(
            Transfer claimed,
            ReconciliationDecision decision,
            Instant now,
            String traceId
    ) {
        int httpStatus;
        String responseBody;
        switch (decision.targetStatus()) {
            case SUCCESS -> {
                httpStatus = 200;
                responseBody = serializeTransferBody(claimed, TransferStatus.SUCCESS, decision.coreTxnId(), null, now);
            }
            case PENDING_VERIFY -> {
                httpStatus = 202;
                responseBody = serializeTransferBody(
                        claimed, TransferStatus.PENDING_VERIFY, null, PENDING_VERIFY_MESSAGE, now
                );
            }
            case FAILED -> {
                httpStatus = 503;
                String failCode = decision.failCode() != null ? decision.failCode() : "CRASH_RECOVERY_NOT_FOUND";
                responseBody = serializeProblemBody(
                        503,
                        failCode,
                        "Transfer Failed During Crash Recovery",
                        "Transfer was not found on Core Banking after recovery; please create a new transfer request.",
                        claimed.getId(),
                        traceId
                );
            }
            default -> {
                return;
            }
        }
        idempotencyKeyRepository.markCompleted(
                claimed.getUserId(),
                claimed.getIdemKey(),
                httpStatus,
                responseBody
        );
    }

    private String mapTransferEventType(TransferStatus targetStatus) {
        return switch (targetStatus) {
            case SUCCESS -> "TRANSFER_COMPLETED";
            case FAILED -> "TRANSFER_FAILED";
            case MANUAL_REVIEW -> "TRANSFER_MANUAL_REVIEW";
            case PENDING_VERIFY -> "TRANSFER_PENDING_VERIFY";
            case PROCESSING -> throw new IllegalStateTransitionException(TransferStatus.PROCESSING, targetStatus);
        };
    }

    private OutboxEvent buildTransferOutboxEvent(
            Transfer transfer,
            String eventType,
            TransferStatus status,
            String coreTxnId,
            String failCode,
            String traceId,
            Instant occurredAt
    ) {
        String eventId = UlidCreator.getMonotonicUlid().toString();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("eventType", eventType);
        payload.put("occurredAt", occurredAt);
        payload.put("traceId", traceId);
        payload.put("transferId", transfer.getId());
        payload.put("userId", transfer.getUserId());
        payload.put("fromAccountMasked", AccountMasker.mask(transfer.getFromAccount()));
        payload.put("toAccountMasked", AccountMasker.mask(transfer.getToAccount()));
        payload.put("amount", transfer.getAmount());
        payload.put("fee", transfer.getFee());
        payload.put("currency", transfer.getCurrency());
        payload.put("status", status.name());
        payload.put("coreTxnId", coreTxnId);
        payload.put("failCode", failCode);

        return OutboxEvent.newEvent(
                eventId,
                transfer.getId(),
                TOPIC_TRANSFER_EVENTS,
                transfer.getId(),
                eventType,
                objectMapper.writeValueAsString(payload),
                traceId,
                occurredAt
        );
    }

    private OutboxEvent buildAuditOutboxEvent(
            Transfer transfer,
            TransferStatus fromStatus,
            TransferStatus targetStatus,
            String action,
            String coreTxnId,
            String failCode,
            String traceId,
            Instant occurredAt
    ) {
        String eventId = UlidCreator.getMonotonicUlid().toString();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("eventType", "TRANSFER_AUDIT_RECORD");
        payload.put("occurredAt", occurredAt);
        payload.put("traceId", traceId);
        payload.put("actorId", ACTOR_SYSTEM_RECONCILER);
        payload.put("aggregateType", "TRANSFER");
        payload.put("aggregateId", transfer.getId());
        payload.put("action", action);
        payload.put("fromStatus", fromStatus.name());
        payload.put("toStatus", targetStatus.name());
        payload.put("amount", transfer.getAmount());
        payload.put("currency", transfer.getCurrency());
        payload.put("fromAccountMasked", AccountMasker.mask(transfer.getFromAccount()));
        payload.put("toAccountMasked", AccountMasker.mask(transfer.getToAccount()));
        payload.put("coreTxnId", coreTxnId);
        payload.put("failCode", failCode);

        return OutboxEvent.newEvent(
                eventId,
                transfer.getId(),
                TOPIC_AUDIT_EVENTS,
                transfer.getId(),
                "TRANSFER_AUDIT_RECORD",
                objectMapper.writeValueAsString(payload),
                traceId,
                occurredAt
        );
    }

    private String serializeTransferBody(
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

    private String serializeProblemBody(
            int status,
            String code,
            String title,
            String detail,
            String transferId,
            String traceId
    ) {
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", PROBLEM_BASE_URI + code.toLowerCase().replace('_', '-'));
        problem.put("title", title);
        problem.put("status", status);
        problem.put("detail", detail);
        problem.put("code", code);
        problem.put("transferId", transferId);
        if (traceId != null && !traceId.isBlank()) {
            problem.put("traceId", traceId);
        }
        return objectMapper.writeValueAsString(problem);
    }

    private String currentTraceId() {
        return MDC.get(TraceContextFilter.MDC_TRACE_ID);
    }
}
