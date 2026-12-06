package io.finflow.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "user_inbox")
public class UserInbox {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 26, nullable = false, updatable = false)
    private String id;

    @Column(name = "user_id", length = 64, nullable = false, updatable = false)
    private String userId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "event_id", length = 26, nullable = false, unique = true, updatable = false)
    private String eventId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "transfer_id", length = 26, nullable = false, updatable = false)
    private String transferId;

    @Column(name = "event_type", length = 64, nullable = false, updatable = false)
    private String eventType;

    @Column(name = "title", length = 128, nullable = false, updatable = false)
    private String title;

    @Column(name = "body", length = 512, nullable = false, updatable = false)
    private String body;

    @Column(name = "trace_id", length = 64, updatable = false)
    private String traceId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected UserInbox() {
    }

    public static UserInbox create(
            String id,
            String userId,
            String eventId,
            String transferId,
            String eventType,
            String title,
            String body,
            String traceId,
            Instant createdAt
    ) {
        UserInbox inbox = new UserInbox();
        inbox.id = id;
        inbox.userId = userId;
        inbox.eventId = eventId;
        inbox.transferId = transferId;
        inbox.eventType = eventType;
        inbox.title = title;
        inbox.body = body;
        inbox.traceId = traceId;
        inbox.createdAt = createdAt;
        return inbox;
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getEventId() {
        return eventId;
    }

    public String getTransferId() {
        return transferId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public String getTraceId() {
        return traceId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getReadAt() {
        return readAt;
    }
}
