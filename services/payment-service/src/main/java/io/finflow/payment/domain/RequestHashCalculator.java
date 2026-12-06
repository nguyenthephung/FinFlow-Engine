package io.finflow.payment.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Computes canonical SHA-256 hex (64 chars) for idempotency payload comparison.
 */
public final class RequestHashCalculator {

    private RequestHashCalculator() {
    }

    public static String compute(
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String currency,
            String description
    ) {
        String normalizedAmount = amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
        String canonical = fromAccount
                + "|" + toAccount
                + "|" + normalizedAmount
                + "|" + currency
                + "|" + Objects.toString(description, "");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
