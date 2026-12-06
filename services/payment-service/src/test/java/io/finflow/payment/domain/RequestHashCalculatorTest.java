package io.finflow.payment.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class RequestHashCalculatorTest {

    @Test
    void compute_equivalentScaleAmounts_produceIdentical64HexHash() {
        String h1 = RequestHashCalculator.compute("1000000001", "1000000002", new BigDecimal("1500000"), "VND", "test");
        String h2 = RequestHashCalculator.compute("1000000001", "1000000002", new BigDecimal("1500000.00"), "VND", "test");

        assertThat(h1).hasSize(64).isEqualTo(h2);
    }

    @Test
    void compute_differentAmountOrAccount_producesDifferentHash() {
        String base = RequestHashCalculator.compute("1000000001", "1000000002", new BigDecimal("100000.00"), "VND", null);
        String diffAmount = RequestHashCalculator.compute("1000000001", "1000000002", new BigDecimal("200000.00"), "VND", null);
        String diffAccount = RequestHashCalculator.compute("1000000001", "1000000003", new BigDecimal("100000.00"), "VND", null);

        assertThat(base).isNotEqualTo(diffAmount);
        assertThat(base).isNotEqualTo(diffAccount);
    }
}
