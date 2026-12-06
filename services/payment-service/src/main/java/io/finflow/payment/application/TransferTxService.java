package io.finflow.payment.application;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.AccountMasker;
import io.finflow.payment.domain.IdempotencyInProgressException;
import io.finflow.payment.domain.IdempotencyKey;
import io.finflow.payment.domain.IdempotencyKeyId;
import io.finflow.payment.domain.IdempotencyKeyReusedException;
import io.finflow.payment.domain.IdempotencyStatus;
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
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Short DB transaction boundaries (TX1 and TX2).
 * NEVER performs HTTP calls or KafkaTemplate.send() inside any @Transactional method.
 */
@Service
public class TransferTxService {

    private static final Logger log = LoggerFactory.getLogger(TransferTxService.class);
    private static final String TOPIC_TRANSFER_EVENTS = "transfer.events";
    private static final String TOPIC_AUDIT_EVENTS = "audit.events";
    private static final BigDecimal ZERO_FEE = new BigDecimal("0.00");
    private static final long STALE_PROCESSING_CHECK_SECONDS = 30L;

    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final TransferRepository transferRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public TransferTxService(
            IdempotencyKeyRepository idempotencyKeyRepository,
            TransferRepository transferRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper
    ) {
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.transferRepository = transferRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * TX1: Atomically claim idempotency key, create PROCESSING transfer, and record TRANSFER_INITIATED outbox event.
     * Commits immediately so no DB connection is held during the outbound Core Banking HTTP call.
     */
    @Transactional
    public Tx1Result beginTransfer(InitiateTransferCommand cmd, String requestHash) {
        int inserted = idempotencyKeyRepository.insertIfAbsent(cmd.userId(), cmd.idempotencyKey(), requestHash);
        if (inserted == 0) {
            IdempotencyKey existing = idempotencyKeyRepository
                    .findById(new IdempotencyKeyId(cmd.userId(), cmd.idempotencyKey()))
                    .orElseThrow(() -> new IllegalStateException("Idempotency key disappeared after conflict"));

            if (!existing.getRequestHash().equals(requestHash)) {
                throw new IdempotencyKeyReusedException();
            }
            if (existing.getStatus() == IdempotencyStatus.IN_PROGRESS) {
                throw new IdempotencyInProgressException();
            }
            int code = existing.getResponseCode() != null ? existing.getResponseCode() : 200;
            return Tx1Result.replayed(code, existing.getResponseBody());
        }

        Instant now = Instant.now();
        String transferId = UlidCreator.getMonotonicUlid().toString();
        BigDecimal normalizedAmount = cmd.amount().setScale(2, RoundingMode.HALF_UP);

        Transfer transfer = Transfer.initiateProcessing(
                transferId,
                cmd.userId(),
                cmd.idempotencyKey(),
                cmd.fromAccount(),
                cmd.toAccount(),
                normalizedAmount,
                ZERO_FEE,
                cmd.currency(),
                cmd.description(),
                now,
                now.plusSeconds(STALE_PROCESSING_CHECK_SECONDS)
        );
        transferRepository.saveAndFlush(transfer);
        idempotencyKeyRepository.bindTransferId(cmd.userId(), cmd.idempotencyKey(), transferId);

        String traceId = currentTraceId();
        outboxEventRepository.save(buildTransferOutboxEvent(
                transfer,
                "TRANSFER_INITIATED",
                TransferStatus.PROCESSING,
                null,
                null,
                traceId,
                now
        ));

        log.info(
                "Transfer initiated transferId={} userId={} from={} to={} amount={} {}",
                transfer.getId(),
                transfer.getUserId(),
                AccountMasker.mask(transfer.getFromAccount()),
                AccountMasker.mask(transfer.getToAccount()),
                transfer.getAmount(),
                transfer.getCurrency()
        );
        return Tx1Result.started(transfer);
    }

    /**
     * TX2: Enforce TransferStatus.canTransitionTo + optimistic-lock update, complete idempotency key,
     * and write transfer.events + audit.events outbox rows atomically.
     */
    @Transactional
    public void finalizeTransfer(Transfer transfer, TransferFinalization finalization) {
        if (!TransferStatus.PROCESSING.canTransitionTo(finalization.targetStatus())) {
            throw new IllegalStateTransitionException(TransferStatus.PROCESSING, finalization.targetStatus());
        }

        int updated = transferRepository.transitionStatus(
                transfer.getId(),
                TransferStatus.PROCESSING.name(),
                transfer.getVersion(),
                finalization.targetStatus().name(),
                finalization.coreTxnId(),
                finalization.failCode(),
                finalization.nextCheckAt()
        );
        if (updated != 1) {
            throw new OptimisticLockingFailureException(
                    "Concurrent state modification detected for transfer " + transfer.getId()
            );
        }

        idempotencyKeyRepository.markCompleted(
                transfer.getUserId(),
                transfer.getIdemKey(),
                finalization.httpStatus(),
                finalization.responseBodyJson()
        );

        Instant now = Instant.now();
        String traceId = currentTraceId();
        String transferEventType = switch (finalization.targetStatus()) {
            case SUCCESS -> "TRANSFER_COMPLETED";
            case PENDING_VERIFY -> "TRANSFER_PENDING_VERIFY";
            case FAILED -> "TRANSFER_FAILED";
            default -> throw new IllegalStateTransitionException(TransferStatus.PROCESSING, finalization.targetStatus());
        };

        outboxEventRepository.save(buildTransferOutboxEvent(
                transfer,
                transferEventType,
                finalization.targetStatus(),
                finalization.coreTxnId(),
                finalization.failCode(),
                traceId,
                now
        ));
        outboxEventRepository.save(buildAuditOutboxEvent(
                transfer,
                finalization.targetStatus(),
                finalization.coreTxnId(),
                finalization.failCode(),
                traceId,
                now
        ));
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
            TransferStatus targetStatus,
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
        payload.put("actorId", transfer.getUserId());
        payload.put("aggregateType", "TRANSFER");
        payload.put("aggregateId", transfer.getId());
        payload.put("action", "TRANSFER_FINALIZED");
        payload.put("fromStatus", TransferStatus.PROCESSING.name());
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

    private String currentTraceId() {
        return MDC.get(TraceContextFilter.MDC_TRACE_ID);
    }
}
