package io.finflow.notification.application;

import io.finflow.notification.domain.NotificationChannel;
import io.finflow.notification.domain.NotificationMessageFormatter;
import io.finflow.notification.domain.TransferEventPayload;
import io.finflow.notification.domain.UserInbox;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Handles noti-ws-inbox delivery (NEVER @Transactional):
 * 1. Short TX: claim (eventId, INBOX_WS) + persist user_inbox (Source of Truth) -> commit.
 * 2. Outside TX: push STOMP message to /topic/users/{userId}/notifications.
 * 3. Short TX: mark notification_log SENT.
 */
@Service
public class WsInboxNotificationService {

    private static final Logger log = LoggerFactory.getLogger(WsInboxNotificationService.class);

    private final NotificationTxService txService;
    private final SimpMessagingTemplate messagingTemplate;
    private final MeterRegistry meterRegistry;

    public WsInboxNotificationService(
            NotificationTxService txService,
            SimpMessagingTemplate messagingTemplate,
            MeterRegistry meterRegistry
    ) {
        this.txService = txService;
        this.messagingTemplate = messagingTemplate;
        this.meterRegistry = meterRegistry;
    }

    public void processEvent(TransferEventPayload event, String traceId) {
        NotificationMessageFormatter.FormattedMessage formatted = NotificationMessageFormatter.format(event);
        String effectiveTraceId = (traceId != null && !traceId.isBlank()) ? traceId : event.traceId();

        // Step 1 (Short TX): Persist user_inbox BEFORE pushing WebSocket
        Optional<UserInbox> claimedInbox = txService.claimInboxAndPersist(
                event,
                formatted.title(),
                formatted.body(),
                effectiveTraceId
        );
        if (claimedInbox.isEmpty()) {
            recordDeliveredMetric("DUPLICATE_SKIPPED");
            log.debug("Skipped duplicate INBOX_WS eventId={}", event.eventId());
            return;
        }

        UserInbox inbox = claimedInbox.get();
        String destination = "/topic/users/" + inbox.getUserId() + "/notifications";

        try {
            // Step 2 (Outside TX): Push STOMP notification (offline users read from GET /api/v1/notifications/inbox)
            messagingTemplate.convertAndSend(destination, InboxNotificationPush.from(inbox));

            // Step 3 (Short TX): Mark SENT
            txService.markSent(event.eventId(), NotificationChannel.INBOX_WS);
            recordDeliveredMetric("SENT");
            log.info(
                    "Delivered INBOX_WS eventId={} inboxId={} userId={} destination={}",
                    event.eventId(),
                    inbox.getId(),
                    inbox.getUserId(),
                    destination
            );
        } catch (RuntimeException ex) {
            txService.markFailed(event.eventId(), NotificationChannel.INBOX_WS, ex.getMessage());
            recordDeliveredMetric("FAILED");
            log.warn("Failed INBOX_WS delivery eventId={} userId={}", event.eventId(), inbox.getUserId(), ex);
            throw ex;
        }
    }

    private void recordDeliveredMetric(String outcome) {
        Counter.builder("finflow.notification.delivered.total")
                .description("Total notification delivery attempts by channel and outcome")
                .tag("channel", NotificationChannel.INBOX_WS.name())
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }
}
