package io.finflow.payment.application;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.payment.config.FinflowProperties;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.AccountMasker;
import io.finflow.payment.domain.ApprovalAlreadyDecidedException;
import io.finflow.payment.domain.ApprovalMakerMismatchException;
import io.finflow.payment.domain.ApprovalNotFoundException;
import io.finflow.payment.domain.ApprovalStatus;
import io.finflow.payment.domain.ApprovalThresholdNotMetException;
import io.finflow.payment.domain.InvalidApprovalStateException;
import io.finflow.payment.domain.MakerCheckerSameUserException;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.PaymentValidationException;
import io.finflow.payment.domain.TransferApproval;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferApprovalRepository;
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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Short DB transaction boundaries for Maker-Checker (transfer_approval).
 * NEVER performs outbound HTTP calls or KafkaTemplate.send() inside any @Transactional method.
 */
@Service
public class ApprovalTxService {

    private static final Logger log = LoggerFactory.getLogger(ApprovalTxService.class);
    private static final String TOPIC_AUDIT_EVENTS = "audit.events";
    private static final BigDecimal DEFAULT_THRESHOLD_VND = new BigDecimal("50000000.00");

    private final TransferApprovalRepository approvalRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final FinflowProperties properties;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public ApprovalTxService(
            TransferApprovalRepository approvalRepository,
            OutboxEventRepository outboxEventRepository,
            FinflowProperties properties,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.approvalRepository = approvalRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @Transactional
    public TransferApproval createApproval(CreateApprovalCommand cmd) {
        String makerId = validateUserId(cmd.makerId(), "X-User-Id");
        validateTransferFields(cmd.fromAccount(), cmd.toAccount(), cmd.amount(), cmd.currency(), cmd.description());

        Instant now = Instant.now();
        String approvalId = UlidCreator.getMonotonicUlid().toString();
        BigDecimal normalizedAmount = cmd.amount().setScale(2, RoundingMode.HALF_UP);
        UUID transferIdemKey = UUID.randomUUID();

        TransferApproval approval = TransferApproval.create(
                approvalId,
                makerId,
                cmd.fromAccount().trim(),
                cmd.toAccount().trim(),
                normalizedAmount,
                cmd.currency(),
                cmd.description(),
                cmd.submitImmediately(),
                transferIdemKey,
                now
        );
        approvalRepository.saveAndFlush(approval);

        String traceId = currentTraceId();
        outboxEventRepository.save(buildApprovalAuditEvent(
                approval,
                "APPROVAL_CREATED",
                makerId,
                null,
                ApprovalStatus.DRAFT.name(),
                null,
                traceId,
                now
        ));
        if (cmd.submitImmediately()) {
            outboxEventRepository.save(buildApprovalAuditEvent(
                    approval,
                    "APPROVAL_SUBMITTED",
                    makerId,
                    ApprovalStatus.DRAFT.name(),
                    ApprovalStatus.PENDING_APPROVAL.name(),
                    null,
                    traceId,
                    now
            ));
        }

        return approval;
    }

    @Transactional
    public TransferApproval editApproval(String approvalId, String rawMakerId, UpdateApprovalCommand cmd) {
        String makerId = validateUserId(rawMakerId, "X-User-Id");
        validateTransferFields(cmd.fromAccount(), cmd.toAccount(), cmd.amount(), cmd.currency(), cmd.description());

        TransferApproval existing = approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ApprovalNotFoundException(approvalId));

        if (!Objects.equals(existing.getMakerId(), makerId)) {
            throw new ApprovalMakerMismatchException(approvalId);
        }
        if (!existing.getStatus().isEditableByMaker()) {
            throw new InvalidApprovalStateException(
                    "Approval " + approvalId + " cannot be edited in state " + existing.getStatus()
            );
        }

        BigDecimal normalizedAmount = cmd.amount().setScale(2, RoundingMode.HALF_UP);
        int updated = approvalRepository.updateDraftOrReturned(
                approvalId,
                makerId,
                existing.getVersion(),
                cmd.fromAccount().trim(),
                cmd.toAccount().trim(),
                normalizedAmount,
                cmd.currency(),
                cmd.description()
        );
        if (updated != 1) {
            throw new InvalidApprovalStateException(
                    "Approval " + approvalId + " was modified concurrently and could not be updated"
            );
        }

        return approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ApprovalNotFoundException(approvalId));
    }

    @Transactional
    public TransferApproval submitApproval(String approvalId, String rawMakerId) {
        String makerId = validateUserId(rawMakerId, "X-User-Id");

        TransferApproval existing = approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ApprovalNotFoundException(approvalId));

        if (!Objects.equals(existing.getMakerId(), makerId)) {
            throw new ApprovalMakerMismatchException(approvalId);
        }
        if (!existing.getStatus().canTransitionTo(ApprovalStatus.PENDING_APPROVAL)) {
            throw new InvalidApprovalStateException(
                    "Approval " + approvalId + " cannot be submitted from state " + existing.getStatus()
            );
        }

        int updated = approvalRepository.submitForApproval(
                approvalId,
                makerId,
                existing.getStatus().name(),
                existing.getVersion()
        );
        if (updated != 1) {
            throw new InvalidApprovalStateException(
                    "Approval " + approvalId + " was modified concurrently and could not be submitted"
            );
        }

        TransferApproval reloaded = approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ApprovalNotFoundException(approvalId));

        outboxEventRepository.save(buildApprovalAuditEvent(
                reloaded,
                "APPROVAL_SUBMITTED",
                makerId,
                existing.getStatus().name(),
                ApprovalStatus.PENDING_APPROVAL.name(),
                null,
                currentTraceId(),
                Instant.now()
        ));
        return reloaded;
    }

    /**
     * TX-Approve: Atomically transitions PENDING_APPROVAL -> APPROVED with maker_id <> checker_id
     * and @Version optimistic lock, and records APPROVAL_APPROVED outbox event.
     * Commits immediately before Phase 1 sync transfer executes.
     */
    @Transactional
    public TransferApproval approveApproval(String approvalId, String rawCheckerId, String rawReason) {
        return decide(approvalId, rawCheckerId, ApprovalStatus.APPROVED, rawReason, false);
    }

    @Transactional
    public TransferApproval rejectApproval(String approvalId, String rawCheckerId, String rawReason) {
        return decide(approvalId, rawCheckerId, ApprovalStatus.REJECTED, rawReason, true);
    }

    @Transactional
    public TransferApproval returnApproval(String approvalId, String rawCheckerId, String rawReason) {
        return decide(approvalId, rawCheckerId, ApprovalStatus.RETURNED, rawReason, true);
    }

    /**
     * TX-Link: Binds the Phase 1 transferId to the APPROVED transfer_approval row.
     */
    @Transactional
    public TransferApproval linkTransfer(String approvalId, String transferId) {
        if (transferId != null && !transferId.isBlank()) {
            approvalRepository.linkTransferId(approvalId, transferId);
        }
        return approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ApprovalNotFoundException(approvalId));
    }

    @Transactional(readOnly = true)
    public TransferApproval getApproval(String approvalId) {
        return approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ApprovalNotFoundException(approvalId));
    }

    @Transactional(readOnly = true)
    public Page<TransferApproval> listApprovals(ApprovalStatus status, String makerId, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        String normalizedMaker = (makerId != null && !makerId.isBlank()) ? makerId.trim() : null;
        return approvalRepository.findFiltered(status, normalizedMaker, PageRequest.of(safePage, safeSize));
    }

    private TransferApproval decide(
            String approvalId,
            String rawCheckerId,
            ApprovalStatus targetStatus,
            String rawReason,
            boolean reasonRequired
    ) {
        String checkerId = validateUserId(rawCheckerId, "X-User-Id");
        String normalizedReason = normalizeReason(rawReason, reasonRequired);

        TransferApproval existing = approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ApprovalNotFoundException(approvalId));

        if (Objects.equals(existing.getMakerId(), checkerId)) {
            log.warn("Self-approval blocked approvalId={} userId={}", approvalId, checkerId);
            recordDecisionMetric("SELF_APPROVAL_BLOCKED");
            throw new MakerCheckerSameUserException(approvalId);
        }

        if (!existing.getStatus().canTransitionTo(targetStatus)) {
            if (existing.getStatus().isDecided()) {
                recordDecisionMetric("CONCURRENT_CONFLICT");
                throw new ApprovalAlreadyDecidedException(approvalId, existing.getStatus());
            }
            throw new InvalidApprovalStateException(
                    "Approval " + approvalId + " cannot transition from " + existing.getStatus() + " to " + targetStatus
            );
        }

        int updated = approvalRepository.decideApproval(
                approvalId,
                existing.getVersion(),
                targetStatus.name(),
                checkerId,
                normalizedReason
        );
        if (updated != 1) {
            recordDecisionMetric("CONCURRENT_CONFLICT");
            throw new ApprovalAlreadyDecidedException(approvalId);
        }

        TransferApproval reloaded = approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ApprovalNotFoundException(approvalId));

        String eventType = switch (targetStatus) {
            case APPROVED -> "APPROVAL_APPROVED";
            case REJECTED -> "APPROVAL_REJECTED";
            case RETURNED -> "APPROVAL_RETURNED";
            default -> throw new InvalidApprovalStateException("Unsupported checker decision: " + targetStatus);
        };

        outboxEventRepository.save(buildApprovalAuditEvent(
                reloaded,
                eventType,
                checkerId,
                existing.getStatus().name(),
                targetStatus.name(),
                normalizedReason,
                currentTraceId(),
                Instant.now()
        ));

        recordDecisionMetric(targetStatus.name());
        log.info(
                "Approval decision approvalId={} status={} makerId={} checkerId={} amount={} from={} to={}",
                approvalId,
                targetStatus,
                reloaded.getMakerId(),
                checkerId,
                reloaded.getAmount(),
                AccountMasker.mask(reloaded.getFromAccount()),
                AccountMasker.mask(reloaded.getToAccount())
        );

        return reloaded;
    }

    private void validateTransferFields(
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String description
    ) {
        if (fromAccount == null || fromAccount.isBlank() || toAccount == null || toAccount.isBlank()) {
            throw new PaymentValidationException("fromAccount and toAccount are required");
        }
        if (Objects.equals(fromAccount.trim(), toAccount.trim())) {
            throw new PaymentValidationException("fromAccount and toAccount must be different");
        }
        if (!"VND".equals(currency)) {
            throw new PaymentValidationException("Unsupported currency; only VND is supported");
        }
        if (description != null && description.length() > 255) {
            throw new PaymentValidationException("description must be at most 255 characters");
        }
        BigDecimal threshold = resolveThresholdVnd();
        if (amount == null || amount.compareTo(threshold) <= 0) {
            throw new ApprovalThresholdNotMetException(threshold);
        }
    }

    private BigDecimal resolveThresholdVnd() {
        FinflowProperties.MakerCheckerProperties mc = properties.makerChecker();
        return (mc != null && mc.thresholdVnd() != null) ? mc.thresholdVnd() : DEFAULT_THRESHOLD_VND;
    }

    private String validateUserId(String rawUserId, String headerName) {
        if (rawUserId == null || rawUserId.isBlank() || rawUserId.trim().length() > 64) {
            throw new PaymentValidationException(
                    "Header '" + headerName + "' must be non-blank and at most 64 characters"
            );
        }
        return rawUserId.trim();
    }

    private String normalizeReason(String rawReason, boolean required) {
        if (rawReason == null || rawReason.isBlank()) {
            if (required) {
                throw new PaymentValidationException("reason is required and must be non-blank");
            }
            return null;
        }
        String trimmed = rawReason.trim();
        if (trimmed.length() > 255) {
            throw new PaymentValidationException("reason must be at most 255 characters");
        }
        return trimmed;
    }

    private OutboxEvent buildApprovalAuditEvent(
            TransferApproval approval,
            String eventType,
            String actorId,
            String fromStatus,
            String toStatus,
            String reason,
            String traceId,
            Instant occurredAt
    ) {
        String eventId = UlidCreator.getMonotonicUlid().toString();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("eventType", eventType);
        payload.put("occurredAt", occurredAt);
        payload.put("traceId", traceId);
        payload.put("actorId", actorId);
        payload.put("aggregateType", "TRANSFER_APPROVAL");
        payload.put("aggregateId", approval.getId());
        payload.put("action", eventType);
        payload.put("makerId", approval.getMakerId());
        payload.put("checkerId", approval.getCheckerId());
        payload.put("fromStatus", fromStatus);
        payload.put("toStatus", toStatus);
        payload.put("amount", approval.getAmount());
        payload.put("currency", approval.getCurrency());
        payload.put("fromAccountMasked", AccountMasker.mask(approval.getFromAccount()));
        payload.put("toAccountMasked", AccountMasker.mask(approval.getToAccount()));
        payload.put("reason", reason);

        return OutboxEvent.newEvent(
                eventId,
                approval.getId(),
                TOPIC_AUDIT_EVENTS,
                approval.getId(),
                eventType,
                objectMapper.writeValueAsString(payload),
                traceId,
                occurredAt
        );
    }

    private void recordDecisionMetric(String decision) {
        Counter.builder("finflow.approval.decisions.total")
                .description("Total Maker-Checker approval decisions and conflicts")
                .tag("decision", decision)
                .register(meterRegistry)
                .increment();
    }

    private String currentTraceId() {
        return MDC.get(TraceContextFilter.MDC_TRACE_ID);
    }
}
