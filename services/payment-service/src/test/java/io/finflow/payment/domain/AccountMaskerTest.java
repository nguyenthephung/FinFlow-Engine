package io.finflow.payment.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccountMaskerTest {

    @Test
    void mask_accountNumber_masksAllButLastFourDigits() {
        assertThat(AccountMasker.mask("1000000001")).isEqualTo("****0001");
        assertThat(AccountMasker.mask("1234")).isEqualTo("****");
        assertThat(AccountMasker.mask(null)).isEqualTo("****");
    }
}
