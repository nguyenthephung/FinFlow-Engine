package io.finflow.notification.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationMessageFormatterTest {

    @Test
    void format_transferCompleted_formatsAmountAndKeepsAccountsMasked() {
        TransferEventPayload event = new TransferEventPayload(
                "01JEX5K9T0Z9Y8X7W6V5U4T3S2",
                "TRANSFER_COMPLETED",
                Instant.parse("2026-12-06T06:00:00Z"),
                "4bf92f3577b34da6a3ce929d0e0e4736",
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "user-001",
                "1000000001",
                "****0002",
                new BigDecimal("1500000"),
                BigDecimal.ZERO,
                "VND",
                "SUCCESS",
                "CORE-123",
                null
        );

        NotificationMessageFormatter.FormattedMessage formatted = NotificationMessageFormatter.format(event);

        assertThat(formatted.title()).isEqualTo("Chuyển tiền thành công");
        assertThat(formatted.body())
                .contains("1,500,000.00 VND")
                .contains("****0001")
                .contains("****0002")
                .doesNotContain("1000000001");
    }

    @Test
    void format_transferFailed_includesFailCode() {
        TransferEventPayload event = new TransferEventPayload(
                "01JEX5K9T0Z9Y8X7W6V5U4T3S3",
                "TRANSFER_FAILED",
                Instant.parse("2026-12-06T06:00:00Z"),
                null,
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "user-001",
                "****0001",
                "****0002",
                new BigDecimal("250000.50"),
                BigDecimal.ZERO,
                "VND",
                "FAILED",
                null,
                "INSUFFICIENT_FUNDS"
        );

        NotificationMessageFormatter.FormattedMessage formatted = NotificationMessageFormatter.format(event);

        assertThat(formatted.title()).isEqualTo("Chuyển tiền thất bại");
        assertThat(formatted.body()).contains("INSUFFICIENT_FUNDS").contains("250,000.50 VND");
    }
}
