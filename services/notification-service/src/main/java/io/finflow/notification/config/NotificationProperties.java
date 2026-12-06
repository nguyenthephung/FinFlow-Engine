package io.finflow.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "finflow.notification")
public record NotificationProperties(
        String topic,
        RetryProperties retry,
        List<String> failSmsForUsers,
        boolean chaosHeaderEnabled,
        WebSocketProperties websocket
) {
    public NotificationProperties {
        if (topic == null || topic.isBlank()) {
            topic = "transfer.events";
        }
        if (retry == null) {
            retry = new RetryProperties(4, 1000L, 2.0, 10000L, true);
        }
        if (failSmsForUsers == null) {
            failSmsForUsers = List.of();
        }
        if (websocket == null || websocket.allowedOriginPatterns() == null || websocket.allowedOriginPatterns().isEmpty()) {
            websocket = new WebSocketProperties(List.of("http://localhost:3000"));
        }
    }

    public record RetryProperties(
            int attempts,
            long delayMs,
            double multiplier,
            long maxDelayMs,
            boolean autoCreateTopics
    ) {
    }

    public record WebSocketProperties(
            List<String> allowedOriginPatterns
    ) {
    }
}
