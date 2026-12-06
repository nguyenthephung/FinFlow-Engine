package io.finflow.notification.infrastructure;

import io.finflow.notification.config.NotificationProperties;
import io.finflow.notification.domain.NotificationChannel;
import io.finflow.notification.domain.SmsEmailDeliveryException;
import io.finflow.notification.domain.TransferEventPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Simulated external SMS & Email gateway.
 * Logs masked notification content only (never raw account numbers) and supports
 * controlled failure injection via config (fail-sms-for-users) or header (X-Simulate-Failure)
 * to test @RetryableTopic and Dead Letter Topic routing.
 */
@Component
public class MockSmsEmailGateway {

    private static final Logger log = LoggerFactory.getLogger(MockSmsEmailGateway.class);

    private final NotificationProperties properties;

    public MockSmsEmailGateway(NotificationProperties properties) {
        this.properties = properties;
    }

    public void send(
            NotificationChannel channel,
            TransferEventPayload event,
            String title,
            String body,
            String simulatedFailureHeader
    ) {
        if (shouldFail(channel, event.userId(), simulatedFailureHeader)) {
            throw new SmsEmailDeliveryException(
                    "Simulated " + channel + " gateway failure for user=" + event.userId()
                            + " eventId=" + event.eventId()
            );
        }
        log.info(
                "Mock {} dispatched eventId={} transferId={} userId={} title=\"{}\" body=\"{}\"",
                channel,
                event.eventId(),
                event.transferId(),
                event.userId(),
                title,
                body
        );
    }

    private boolean shouldFail(NotificationChannel channel, String userId, String simulatedFailureHeader) {
        if (userId != null && properties.failSmsForUsers().contains(userId)) {
            return true;
        }
        if (properties.chaosHeaderEnabled() && simulatedFailureHeader != null && !simulatedFailureHeader.isBlank()) {
            String normalized = simulatedFailureHeader.trim().toUpperCase();
            return "ALL".equals(normalized) || channel.name().equals(normalized);
        }
        return false;
    }
}
