package io.finflow.notification.application;

import io.finflow.notification.domain.NotificationChannel;
import io.finflow.notification.domain.NotificationMessageFormatter;
import io.finflow.notification.domain.TransferEventPayload;
import io.finflow.notification.infrastructure.MockSmsEmailGateway;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * Handles noti-sms-email delivery (NEVER @Transactional):
 * Processes SMS and EMAIL channels independently for terminal/escalation transfer events
 * (TRANSFER_COMPLETED, TRANSFER_FAILED, TRANSFER_MANUAL_REVIEW), skipping TRANSFER_INITIATED.
 */
@Service
public class SmsEmailNotificationService {

    private static final Logger log = LoggerFactory.getLogger(SmsEmailNotificationService.class);
    private static final Set<String> ELIGIBLE_EVENT_TYPES = Set.of(
            "TRANSFER_COMPLETED",
            "TRANSFER_FAILED",
            "TRANSFER_MANUAL_REVIEW"
    );
    private static final List<NotificationChannel> CHANNELS = List.of(
            NotificationChannel.SMS,
            NotificationChannel.EMAIL
    );

    private final NotificationTxService txService;
    private final MockSmsEmailGateway mockSmsEmailGateway;
    private final MeterRegistry meterRegistry;

    public SmsEmailNotificationService(
            NotificationTxService txService,
            MockSmsEmailGateway mockSmsEmailGateway,
            MeterRegistry meterRegistry
    ) {
        this.txService = txService;
        this.mockSmsEmailGateway = mockSmsEmailGateway;
        this.meterRegistry = meterRegistry;
    }

    public void processEvent(TransferEventPayload event, String simulatedFailureHeader) {
        if (event.eventType() == null || !ELIGIBLE_EVENT_TYPES.contains(event.eventType())) {
            log.debug("Skipping SMS/EMAIL for non-eligible eventType={} eventId={}", event.eventType(), event.eventId());
            return;
        }

        NotificationMessageFormatter.FormattedMessage formatted = NotificationMessageFormatter.format(event);
        RuntimeException lastFailure = null;

        for (NotificationChannel channel : CHANNELS) {
            boolean claimed = txService.claimChannel(event.eventId(), channel);
            if (!claimed) {
                recordDeliveredMetric(channel, "DUPLICATE_SKIPPED");
                log.debug("Skipped duplicate {} eventId={}", channel, event.eventId());
                continue;
            }

            try {
                // Outside DB TX: invoke mock external gateway
                mockSmsEmailGateway.send(channel, event, formatted.title(), formatted.body(), simulatedFailureHeader);
                txService.markSent(event.eventId(), channel);
                recordDeliveredMetric(channel, "SENT");
            } catch (RuntimeException ex) {
                txService.markFailed(event.eventId(), channel, ex.getMessage());
                recordDeliveredMetric(channel, "FAILED");
                log.warn("Failed {} delivery eventId={} userId={}", channel, event.eventId(), event.userId(), ex);
                lastFailure = ex;
            }
        }

        if (lastFailure != null) {
            throw lastFailure;
        }
    }

    private void recordDeliveredMetric(NotificationChannel channel, String outcome) {
        Counter.builder("finflow.notification.delivered.total")
                .description("Total notification delivery attempts by channel and outcome")
                .tag("channel", channel.name())
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }
}
