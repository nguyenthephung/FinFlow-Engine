package io.finflow.core.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccountMaskerTest {

    @Test
    void mask_standardAccountNumber_keepsLastFourDigits() {
        assertThat(AccountMasker.mask("1000000001")).isEqualTo("****0001");
    }

    @Test
    void mask_shortOrNullAccountNumber_returnsFourStars() {
        assertThat(AccountMasker.mask(null)).isEqualTo("****");
        assertThat(AccountMasker.mask("")).isEqualTo("****");
        assertThat(AccountMasker.mask("1234")).isEqualTo("****");
    }
}
