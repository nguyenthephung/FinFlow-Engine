package io.finflow.notification.api;

import io.finflow.notification.domain.NotificationLog;

import java.time.Instant;

public record NotificationLogResponse(
        String eventId,
        String channel,
        String status,
        int attempts,
        Instant sentAt,
        String lastError
) {
    public static NotificationLogResponse from(NotificationLog log) {
        return new NotificationLogResponse(
                log.getEventId(),
                log.getChannel().name(),
                log.getStatus().name(),
                log.getAttempts(),
                log.getSentAt(),
                log.getLastError()
        );
    }
}
