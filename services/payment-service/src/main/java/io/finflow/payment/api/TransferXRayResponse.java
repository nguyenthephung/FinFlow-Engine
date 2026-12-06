package io.finflow.payment.api;

import io.finflow.payment.application.TransferQueryService;
import io.finflow.payment.domain.IdempotencyKey;
import io.finflow.payment.domain.IdempotencyStatus;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.OutboxStatus;

import java.time.Instant;
import java.util.List;

public record TransferXRayResponse(
        TransferResponse transfer,
        IdempotencyMetadata idempotency,
        List<OutboxEventSummary> outboxEvents
) {
    public record IdempotencyMetadata(
            IdempotencyStatus status,
            Integer responseCode,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static IdempotencyMetadata from(IdempotencyKey key) {
            if (key == null) {
                return null;
            }
            return new IdempotencyMetadata(
                    key.getStatus(),
                    key.getResponseCode(),
                    key.getCreatedAt(),
                    key.getUpdatedAt()
            );
        }
    }

    public record OutboxEventSummary(
            String id,
            String topic,
            String eventType,
            OutboxStatus status,
            String traceId,
            Instant createdAt
    ) {
        public static OutboxEventSummary from(OutboxEvent event) {
            return new OutboxEventSummary(
                    event.getId(),
                    event.getTopic(),
                    event.getEventType(),
                    event.getStatus(),
                    event.getTraceId(),
                    event.getCreatedAt()
            );
        }
    }

    public static TransferXRayResponse from(TransferQueryService.TransferXRayData data) {
        return new TransferXRayResponse(
                TransferResponse.from(data.transfer()),
                IdempotencyMetadata.from(data.idempotencyKey()),
                data.outboxEvents().stream().map(OutboxEventSummary::from).toList()
        );
    }
}
