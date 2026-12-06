package io.finflow.payment.domain;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UuidV4ValidatorTest {

    @Test
    void parseOrThrow_validUuidV4_returnsUuid() {
        UUID generated = UUID.randomUUID();
        assertThat(UuidV4Validator.parseOrThrow(generated.toString())).isEqualTo(generated);
    }

    @Test
    void parseOrThrow_nonV4OrInvalidString_throwsValidationException() {
        // Version 1 UUID
        assertThatThrownBy(() -> UuidV4Validator.parseOrThrow("6ba7b810-9dad-11d1-80b4-00c04fd430c8"))
                .isInstanceOf(PaymentValidationException.class);
        assertThatThrownBy(() -> UuidV4Validator.parseOrThrow("not-a-uuid"))
                .isInstanceOf(PaymentValidationException.class);
        assertThatThrownBy(() -> UuidV4Validator.parseOrThrow(" "))
                .isInstanceOf(PaymentValidationException.class);
    }
}
