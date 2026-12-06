package io.finflow.notification.application;

import io.finflow.notification.domain.UserInbox;

import java.time.Instant;

public record InboxNotificationPush(
        String inboxId,
        String eventId,
        String transferId,
        String eventType,
        String title,
        String body,
        String traceId,
        Instant createdAt
) {
    public static InboxNotificationPush from(UserInbox inbox) {
        return new InboxNotificationPush(
                inbox.getId(),
                inbox.getEventId(),
                inbox.getTransferId(),
                inbox.getEventType(),
                inbox.getTitle(),
                inbox.getBody(),
                inbox.getTraceId(),
                inbox.getCreatedAt()
        );
    }
}
