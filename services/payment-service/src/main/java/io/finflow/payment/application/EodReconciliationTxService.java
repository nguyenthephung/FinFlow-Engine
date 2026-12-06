package io.finflow.payment.application;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.payment.config.TraceContextFilter;
import io.finflow.payment.domain.InvalidReconExceptionStateException;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.ReconException;
import io.finflow.payment.domain.ReconExceptionNotFoundException;
import io.finflow.payment.domain.ReconExceptionStatus;
import io.finflow.payment.domain.ReconExceptionType;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.ReconExceptionRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Short DB transaction boundaries for EOD Reconciliation T+0 (TX-Read and TX-Write).
 * NEVER performs outbound HTTP calls or KafkaTemplate.send() inside any @Transactional method.
 */
@Service
public class EodReconciliationTxService {

    private static final String TOPIC_AUDIT_EVENTS = "audit.events";

    private final TransferRepository transferRepository;
    private final ReconExceptionRepository reconExceptionRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public EodReconciliationTxService(
            TransferRepository transferRepository,
            ReconExceptionRepository reconExceptionRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper
    ) {
        this.transferRepository = transferRepository;
        this.reconExceptionRepository = reconExceptionRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<Transfer> loadTransfersForDate(LocalDate reconDate) {
        Instant startOfDayUtc = reconDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant endOfDayUtc = reconDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return transferRepository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtAscIdAsc(
                startOfDayUtc,
                endOfDayUtc
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Transfer> loadTransfersByIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<String, Transfer> byId = new LinkedHashMap<>();
        for (Transfer transfer : transferRepository.findAllById(ids)) {
            byId.put(transfer.getId(), transfer);
        }
        return byId;
    }

    @Transactional
    public int persistExceptionsAndAudit(
            LocalDate reconDate,
            String operatorId,
            int paymentTransfersChecked,
            int coreEntriesChecked,
            int matchedCount,
            List<DetectedReconException> detectedExceptions,
            Map<String, Integer> breakdown,
            Instant executedAt
    ) {
        int newlyRecorded = 0;
        for (DetectedReconException detected : detectedExceptions) {
            String exceptionId = UlidCreator.getMonotonicUlid().toString();
            int inserted = reconExceptionRepository.insertIfAbsent(
                    exceptionId,
                    reconDate,
                    detected.transferId(),
                    detected.type().name(),
                    detected.ourStatus(),
                    detected.coreStatus(),
                    detected.ourAmount(),
                    detected.coreAmount(),
                    detected.coreTxnId()
            );
            newlyRecorded += inserted;
        }

        String auditEventId = UlidCreator.getMonotonicUlid().toString();
        String traceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
        Map<String, Object> auditPayload = new LinkedHashMap<>();
        auditPayload.put("eventId", auditEventId);
        auditPayload.put("eventType", "EOD_RECONCILIATION_COMPLETED");
        auditPayload.put("occurredAt", executedAt);
        auditPayload.put("traceId", traceId);
        auditPayload.put("actorId", operatorId);
        auditPayload.put("aggregateType", "EOD_RECONCILIATION");
        auditPayload.put("aggregateId", auditEventId);
        auditPayload.put("reconDate", reconDate.toString());
        auditPayload.put("paymentTransfersChecked", paymentTransfersChecked);
        auditPayload.put("coreEntriesChecked", coreEntriesChecked);
        auditPayload.put("matchedCount", matchedCount);
        auditPayload.put("exceptionsDetected", detectedExceptions.size());
        auditPayload.put("newExceptionsRecorded", newlyRecorded);
        auditPayload.put("breakdown", breakdown);

        outboxEventRepository.save(OutboxEvent.newEvent(
                auditEventId,
                auditEventId,
                TOPIC_AUDIT_EVENTS,
                reconDate.toString(),
                "EOD_RECONCILIATION_COMPLETED",
                objectMapper.writeValueAsString(auditPayload),
                traceId,
                executedAt
        ));

        return newlyRecorded;
    }

    @Transactional(readOnly = true)
    public Page<ReconException> listExceptions(
            LocalDate date,
            ReconExceptionStatus status,
            ReconExceptionType type,
            Pageable pageable
    ) {
        Specification<ReconException> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (date != null) {
                predicates.add(cb.equal(root.get("reconDate"), date));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return reconExceptionRepository.findAll(spec, pageable);
    }

    @Transactional
    public ReconException updateExceptionStatus(
            String id,
            ReconExceptionStatus targetStatus,
            String resolutionNote,
            String operatorId
    ) {
        ReconException current = reconExceptionRepository.findById(id)
                .orElseThrow(() -> new ReconExceptionNotFoundException(id));

        if (!current.getStatus().canTransitionTo(targetStatus)) {
            throw new InvalidReconExceptionStateException(
                    "Cannot transition reconciliation exception " + id
                            + " from " + current.getStatus() + " to " + targetStatus
            );
        }

        int updated = reconExceptionRepository.transitionStatus(
                current.getId(),
                current.getStatus().name(),
                current.getVersion(),
                targetStatus.name(),
                resolutionNote
        );
        if (updated == 0) {
            throw new InvalidReconExceptionStateException(
                    "Reconciliation exception " + id + " was modified concurrently; please retry"
            );
        }

        Instant now = Instant.now();
        String auditEventId = UlidCreator.getMonotonicUlid().toString();
        String traceId = MDC.get(TraceContextFilter.MDC_TRACE_ID);
        Map<String, Object> auditPayload = new LinkedHashMap<>();
        auditPayload.put("eventId", auditEventId);
        auditPayload.put("eventType", "RECON_EXCEPTION_UPDATED");
        auditPayload.put("occurredAt", now);
        auditPayload.put("traceId", traceId);
        auditPayload.put("actorId", operatorId);
        auditPayload.put("aggregateType", "RECON_EXCEPTION");
        auditPayload.put("aggregateId", current.getId());
        auditPayload.put("transferId", current.getTransferId());
        auditPayload.put("reconDate", current.getReconDate().toString());
        auditPayload.put("exceptionType", current.getType().name());
        auditPayload.put("fromStatus", current.getStatus().name());
        auditPayload.put("toStatus", targetStatus.name());
        auditPayload.put("resolutionNote", resolutionNote);

        outboxEventRepository.save(OutboxEvent.newEvent(
                auditEventId,
                current.getId(),
                TOPIC_AUDIT_EVENTS,
                current.getTransferId(),
                "RECON_EXCEPTION_UPDATED",
                objectMapper.writeValueAsString(auditPayload),
                traceId,
                now
        ));

        return reconExceptionRepository.findById(id)
                .orElseThrow(() -> new ReconExceptionNotFoundException(id));
    }
}
