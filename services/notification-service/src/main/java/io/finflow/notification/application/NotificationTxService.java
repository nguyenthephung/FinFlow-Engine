package io.finflow.notification.application;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.notification.domain.InboxItemNotFoundException;
import io.finflow.notification.domain.NotificationChannel;
import io.finflow.notification.domain.NotificationLog;
import io.finflow.notification.domain.TransferEventPayload;
import io.finflow.notification.domain.UserInbox;
import io.finflow.notification.infrastructure.NotificationLogRepository;
import io.finflow.notification.infrastructure.UserInboxRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Short DB transaction boundaries for notification-service.
 * NEVER performs STOMP WebSocket sends or external gateway calls inside @Transactional.
 */
@Service
public class NotificationTxService {

    private static final int MAX_ERROR_LENGTH = 500;
    private static final Pattern LONG_DIGIT_RUN = Pattern.compile("\\b\\d{8,}\\b");

    private final NotificationLogRepository notificationLogRepository;
    private final UserInboxRepository userInboxRepository;

    public NotificationTxService(
            NotificationLogRepository notificationLogRepository,
            UserInboxRepository userInboxRepository
    ) {
        this.notificationLogRepository = notificationLogRepository;
        this.userInboxRepository = userInboxRepository;
    }

    /**
     * Step 1 for noti-ws-inbox:
     * Claims (eventId, INBOX_WS) and inserts user_inbox atomically in the SAME short DB transaction.
     * Returns empty if this event was already SENT or is currently PROCESSING.
     */
    @Transactional
    public Optional<UserInbox> claimInboxAndPersist(
            TransferEventPayload event,
            String title,
            String body,
            String traceId
    ) {
        if (!claimChannelInternal(event.eventId(), NotificationChannel.INBOX_WS)) {
            return Optional.empty();
        }

        String inboxId = UlidCreator.getMonotonicUlid().toString();
        Instant createdAt = event.occurredAt() != null ? event.occurredAt() : Instant.now();
        userInboxRepository.insertIfAbsent(
                inboxId,
                event.userId(),
                event.eventId(),
                event.transferId(),
                event.eventType(),
                title,
                body,
                traceId,
                createdAt
        );

        return userInboxRepository.findByEventId(event.eventId());
    }

    /**
     * Step 1 for noti-sms-email:
     * Claims (eventId, channel) idempotently. Returns true if newly claimed or reclaimed from FAILED;
     * returns false if already SENT or currently PROCESSING.
     */
    @Transactional
    public boolean claimChannel(String eventId, NotificationChannel channel) {
        return claimChannelInternal(eventId, channel);
    }

    @Transactional
    public void markSent(String eventId, NotificationChannel channel) {
        notificationLogRepository.markSent(eventId, channel.name());
    }

    @Transactional
    public void markFailed(String eventId, NotificationChannel channel, String errorMessage) {
        notificationLogRepository.markFailed(eventId, channel.name(), sanitizeError(errorMessage));
    }

    @Transactional
    public void markDlt(String eventId, NotificationChannel channel, String errorMessage) {
        notificationLogRepository.markDlt(eventId, channel.name(), sanitizeError(errorMessage));
    }

    @Transactional(readOnly = true)
    public InboxQueryResult getInbox(String userId, boolean unreadOnly, Pageable pageable) {
        Page<UserInbox> page = unreadOnly
                ? userInboxRepository.findByUserIdAndReadAtIsNullOrderByIdDesc(userId, pageable)
                : userInboxRepository.findByUserIdOrderByIdDesc(userId, pageable);
        long unreadCount = userInboxRepository.countByUserIdAndReadAtIsNull(userId);
        return new InboxQueryResult(page, unreadCount);
    }

    @Transactional
    public UserInbox markInboxRead(String id, String userId) {
        int updated = userInboxRepository.markRead(id, userId);
        if (updated == 0) {
            throw new InboxItemNotFoundException(id);
        }
        return userInboxRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new InboxItemNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<NotificationLog> getLogsByEventId(String eventId) {
        return notificationLogRepository.findByIdEventIdOrderByIdChannelAsc(eventId);
    }

    private boolean claimChannelInternal(String eventId, NotificationChannel channel) {
        int inserted = notificationLogRepository.insertProcessingIfAbsent(eventId, channel.name());
        if (inserted == 1) {
            return true;
        }
        // Row already exists: allow reclaim ONLY if previous attempt FAILED (for @RetryableTopic retries).
        return notificationLogRepository.reclaimFailed(eventId, channel.name()) == 1;
    }

    private String sanitizeError(String error) {
        if (error == null || error.isBlank()) {
            return "Notification delivery failed";
        }
        String masked = LONG_DIGIT_RUN.matcher(error).replaceAll("****");
        return masked.length() <= MAX_ERROR_LENGTH ? masked : masked.substring(0, MAX_ERROR_LENGTH);
    }

    public record InboxQueryResult(Page<UserInbox> page, long unreadCount) {
    }
}
