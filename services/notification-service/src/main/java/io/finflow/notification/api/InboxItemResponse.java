package io.finflow.notification.api;

import io.finflow.notification.domain.UserInbox;

import java.time.Instant;

public record InboxItemResponse(
        String id,
        String userId,
        String eventId,
        String transferId,
        String eventType,
        String title,
        String body,
        String traceId,
        Instant createdAt,
        Instant readAt
) {
    public static InboxItemResponse from(UserInbox inbox) {
        return new InboxItemResponse(
                inbox.getId(),
                inbox.getUserId(),
                inbox.getEventId(),
                inbox.getTransferId(),
                inbox.getEventType(),
                inbox.getTitle(),
                inbox.getBody(),
                inbox.getTraceId(),
                inbox.getCreatedAt(),
                inbox.getReadAt()
        );
    }
}
