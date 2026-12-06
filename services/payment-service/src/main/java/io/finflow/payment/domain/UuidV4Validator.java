package io.finflow.payment.domain;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Strict RFC 4122 UUID v4 validator for Idempotency-Key headers.
 */
public final class UuidV4Validator {

    private static final Pattern UUID_V4_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$"
    );

    private UuidV4Validator() {
    }

    public static UUID parseOrThrow(String raw) {
        if (raw == null || raw.isBlank() || !UUID_V4_PATTERN.matcher(raw.trim()).matches()) {
            throw new PaymentValidationException("Header 'Idempotency-Key' must be a valid UUID v4");
        }
        return UUID.fromString(raw.trim());
    }
}
