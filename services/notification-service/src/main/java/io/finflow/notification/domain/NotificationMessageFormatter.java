package io.finflow.notification.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Formats user-facing notification titles and bodies while guaranteeing account numbers are masked.
 */
public final class NotificationMessageFormatter {

    private NotificationMessageFormatter() {
    }

    public static FormattedMessage format(TransferEventPayload event) {
        String amountStr = formatAmount(event.amount());
        String currency = (event.currency() == null || event.currency().isBlank()) ? "VND" : event.currency();
        String fromMasked = ensureMasked(event.fromAccountMasked());
        String toMasked = ensureMasked(event.toAccountMasked());
        String transferId = event.transferId() != null ? event.transferId() : "N/A";
        String eventType = event.eventType() != null ? event.eventType() : "TRANSFER_EVENT";

        return switch (eventType) {
            case "TRANSFER_COMPLETED" -> new FormattedMessage(
                    "Chuyển tiền thành công",
                    String.format(
                            "Đã chuyển %s %s từ %s đến %s (Mã GD: %s).",
                            amountStr, currency, fromMasked, toMasked, transferId
                    )
            );
            case "TRANSFER_FAILED" -> new FormattedMessage(
                    "Chuyển tiền thất bại",
                    String.format(
                            "Giao dịch %s %s từ %s đến %s thất bại%s (Mã GD: %s).",
                            amountStr,
                            currency,
                            fromMasked,
                            toMasked,
                            event.failCode() != null && !event.failCode().isBlank() ? " (" + event.failCode() + ")" : "",
                            transferId
                    )
            );
            case "TRANSFER_PENDING_VERIFY" -> new FormattedMessage(
                    "Giao dịch đang xác minh",
                    String.format(
                            "Giao dịch %s %s từ %s đến %s đang được hệ thống đối soát với Core Banking (Mã GD: %s).",
                            amountStr, currency, fromMasked, toMasked, transferId
                    )
            );
            case "TRANSFER_MANUAL_REVIEW" -> new FormattedMessage(
                    "Giao dịch chờ kiểm tra thủ công",
                    String.format(
                            "Giao dịch %s %s từ %s đến %s đã được chuyển sang bộ phận vận hành kiểm tra (Mã GD: %s).",
                            amountStr, currency, fromMasked, toMasked, transferId
                    )
            );
            case "TRANSFER_INITIATED" -> new FormattedMessage(
                    "Khởi tạo giao dịch chuyển tiền",
                    String.format(
                            "Đang xử lý giao dịch %s %s từ %s đến %s (Mã GD: %s).",
                            amountStr, currency, fromMasked, toMasked, transferId
                    )
            );
            default -> new FormattedMessage(
                    "Cập nhật giao dịch",
                    String.format(
                            "Giao dịch %s %s từ %s đến %s có trạng thái %s (Mã GD: %s).",
                            amountStr,
                            currency,
                            fromMasked,
                            toMasked,
                            event.status() != null ? event.status() : eventType,
                            transferId
                    )
            );
        };
    }

    public static String ensureMasked(String account) {
        if (account == null || account.isBlank()) {
            return "****";
        }
        String trimmed = account.trim();
        if (trimmed.startsWith("****")) {
            return trimmed;
        }
        if (trimmed.length() <= 4) {
            return "****";
        }
        return "****" + trimmed.substring(trimmed.length() - 4);
    }

    private static String formatAmount(BigDecimal amount) {
        BigDecimal scaled = (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.US);
        DecimalFormat df = new DecimalFormat("#,##0.00", symbols);
        return df.format(scaled);
    }

    public record FormattedMessage(String title, String body) {
    }
}
