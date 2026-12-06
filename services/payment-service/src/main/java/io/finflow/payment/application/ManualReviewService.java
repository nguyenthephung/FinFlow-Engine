package io.finflow.payment.application;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.AccountMasker;
import io.finflow.payment.domain.IllegalStateTransitionException;
import io.finflow.payment.domain.InvalidTransferStateException;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.PaymentValidationException;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferNotFoundException;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class ManualReviewService {

    private static final Logger log = LoggerFactory.getLogger(ManualReviewService.class);
    private static final String TOPIC_TRANSFER_EVENTS = "transfer.events";
    private static final String TOPIC_AUDIT_EVENTS = "audit.events";
    private static final String FAIL_CODE_MANUAL_RESOLVED = "MANUAL_RESOLVED_FAILED";

    private final TransferRepository transferRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public ManualReviewService(
            TransferRepository transferRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.transferRepository = transferRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @Transactional(readOnly = true)
    public Page<Transfer> listManualReview(int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        return transferRepository.findByStatusOrderByUpdatedAtDesc(
                TransferStatus.MANUAL_REVIEW,
                PageRequest.of(safePage, safeSize)
        );
    }

    @Transactional
    public Transfer resolveManualReview(String transferId, String rawOperatorId, ManualResolveCommand cmd) {
        String operatorId = validateAndNormalizeOperatorId(rawOperatorId);
        validateCommand(cmd);

        Transfer transfer = transferRepository.findById(transferId)
                .orElseThrow(() -> new TransferNotFoundException(transferId));

        if (transfer.getStatus() != TransferStatus.MANUAL_REVIEW) {
            throw new InvalidTransferStateException(
                    "Transfer " + transferId + " is in state " + transfer.getStatus() + ", expected MANUAL_REVIEW"
            );
        }

        TransferStatus targetStatus = cmd.resolution();
        if (!TransferStatus.MANUAL_REVIEW.canTransitionTo(targetStatus)) {
            throw new IllegalStateTransitionException(TransferStatus.MANUAL_REVIEW, targetStatus);
        }

        String normalizedCoreTxnId = targetStatus == TransferStatus.SUCCESS ? cmd.coreTxnId().trim() : null;
        String failCode = targetStatus == TransferStatus.FAILED ? FAIL_CODE_MANUAL_RESOLVED : null;
        String reason = cmd.reason().trim();

        int updated = transferRepository.transitionStatus(
                transfer.getId(),
                TransferStatus.MANUAL_REVIEW.name(),
                transfer.getVersion(),
                targetStatus.name(),
                normalizedCoreTxnId,
                failCode,
                null
        );
        if (updated != 1) {
            throw new InvalidTransferStateException(
                    "Transfer " + transferId + " was already resolved or modified concurrently"
            );
        }

        Instant now = Instant.now();
        String traceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
        String transferEventType = targetStatus == TransferStatus.SUCCESS
                ? "TRANSFER_COMPLETED"
                : "TRANSFER_FAILED";

        outboxEventRepository.save(buildTransferOutboxEvent(
                transfer, transferEventType, targetStatus, normalizedCoreTxnId, failCode, traceId, now
        ));
        outboxEventRepository.save(buildAuditOutboxEvent(
                transfer, operatorId, targetStatus, normalizedCoreTxnId, failCode, reason, traceId, now
        ));

        Counter.builder("finflow.transfer.manual_resolved.total")
                .description("Total MANUAL_REVIEW transfers resolved by operators")
                .tag("resolution", targetStatus.name())
                .register(meterRegistry)
                .increment();

        log.info(
                "Manual review resolved transferId={} operatorId={} resolution={} coreTxnId={}",
                transferId,
                operatorId,
                targetStatus,
                normalizedCoreTxnId
        );

        return transferRepository.findById(transferId)
                .orElseThrow(() -> new TransferNotFoundException(transferId));
    }

    private String validateAndNormalizeOperatorId(String rawOperatorId) {
        if (rawOperatorId == null || rawOperatorId.isBlank() || rawOperatorId.trim().length() > 64) {
            throw new PaymentValidationException("Header 'X-Operator-Id' must be non-blank and at most 64 characters");
        }
        return rawOperatorId.trim();
    }

    private void validateCommand(ManualResolveCommand cmd) {
        if (cmd == null || cmd.resolution() == null) {
            throw new PaymentValidationException("resolution is required and must be SUCCESS or FAILED");
        }
        if (cmd.resolution() != TransferStatus.SUCCESS && cmd.resolution() != TransferStatus.FAILED) {
            throw new PaymentValidationException("resolution must be SUCCESS or FAILED");
        }
        if (cmd.reason() == null || cmd.reason().isBlank() || cmd.reason().trim().length() > 255) {
            throw new PaymentValidationException("reason must be non-blank and at most 255 characters");
        }
        if (cmd.resolution() == TransferStatus.SUCCESS) {
            if (cmd.coreTxnId() == null || cmd.coreTxnId().isBlank() || cmd.coreTxnId().trim().length() > 64) {
                throw new PaymentValidationException("coreTxnId is required (max 64 chars) when resolution is SUCCESS");
            }
        } else {
            if (cmd.coreTxnId() != null && !cmd.coreTxnId().isBlank()) {
                throw new PaymentValidationException("coreTxnId must be empty when resolution is FAILED");
            }
        }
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
            String operatorId,
            TransferStatus targetStatus,
            String coreTxnId,
            String failCode,
            String reason,
            String traceId,
            Instant occurredAt
    ) {
        String eventId = UlidCreator.getMonotonicUlid().toString();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("eventType", "TRANSFER_AUDIT_RECORD");
        payload.put("occurredAt", occurredAt);
        payload.put("traceId", traceId);
        payload.put("actorId", operatorId);
        payload.put("aggregateType", "TRANSFER");
        payload.put("aggregateId", transfer.getId());
        payload.put("action", "TRANSFER_MANUAL_RESOLVED");
        payload.put("fromStatus", TransferStatus.MANUAL_REVIEW.name());
        payload.put("toStatus", targetStatus.name());
        payload.put("amount", transfer.getAmount());
        payload.put("currency", transfer.getCurrency());
        payload.put("fromAccountMasked", AccountMasker.mask(transfer.getFromAccount()));
        payload.put("toAccountMasked", AccountMasker.mask(transfer.getToAccount()));
        payload.put("coreTxnId", coreTxnId);
        payload.put("failCode", failCode);
        payload.put("reason", reason);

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
}
