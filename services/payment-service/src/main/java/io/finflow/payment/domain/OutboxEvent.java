package io.finflow.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "outbox_event")
public class OutboxEvent {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 26, nullable = false, updatable = false)
    private String id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "aggregate_id", length = 26, nullable = false, updatable = false)
    private String aggregateId;

    @Column(name = "topic", length = 64, nullable = false, updatable = false)
    private String topic;

    @Column(name = "event_key", length = 64, nullable = false, updatable = false)
    private String eventKey;

    @Column(name = "event_type", length = 64, nullable = false, updatable = false)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", columnDefinition = "jsonb", nullable = false, updatable = false)
    private String payload;

    @Column(name = "trace_id", length = 64, updatable = false)
    private String traceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private OutboxStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "last_error", length = 512)
    private String lastError;

    protected OutboxEvent() {
    }

    public static OutboxEvent newEvent(
            String id,
            String aggregateId,
            String topic,
            String eventKey,
            String eventType,
            String payload,
            String traceId,
            Instant createdAt
    ) {
        OutboxEvent event = new OutboxEvent();
        event.id = id;
        event.aggregateId = aggregateId;
        event.topic = topic;
        event.eventKey = eventKey;
        event.eventType = eventType;
        event.payload = payload;
        event.traceId = traceId;
        event.status = OutboxStatus.NEW;
        event.retryCount = 0;
        event.createdAt = createdAt;
        return event;
    }

    public String getId() {
        return id;
    }

    public String getAggregateId() {
        return aggregateId;
    }

    public String getTopic() {
        return topic;
    }

    public String getEventKey() {
        return eventKey;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public String getTraceId() {
        return traceId;
    }

    public OutboxStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public String getLastError() {
        return lastError;
    }
}
