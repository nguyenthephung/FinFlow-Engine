package io.finflow.payment.application;

import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Short DB transaction boundaries for the Outbox Relay (TX-Claim and TX-MarkSent).
 * NEVER invokes KafkaTemplate.send() inside any @Transactional method.
 */
@Service
public class OutboxRelayTxService {

    private static final int MAX_ERROR_LENGTH = 500;

    private final OutboxEventRepository outboxEventRepository;

    public OutboxRelayTxService(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional
    public List<OutboxEvent> claimBatch(int batchSize, int leaseSeconds) {
        return outboxEventRepository.claimBatch(batchSize, leaseSeconds);
    }

    @Transactional
    public void markOutcomes(List<String> succeededIds, List<FailedOutboxEntry> failedEntries) {
        if (succeededIds != null && !succeededIds.isEmpty()) {
            outboxEventRepository.markSent(succeededIds);
        }
        if (failedEntries != null) {
            for (FailedOutboxEntry failed : failedEntries) {
                outboxEventRepository.markFailed(
                        failed.id(),
                        failed.backoffSeconds(),
                        truncateError(failed.errorMessage())
                );
            }
        }
    }

    private String truncateError(String error) {
        if (error == null || error.isBlank()) {
            return "Kafka publish failed";
        }
        if (error.length() <= MAX_ERROR_LENGTH) {
            return error;
        }
        return error.substring(0, MAX_ERROR_LENGTH);
    }
}
