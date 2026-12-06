package io.finflow.core.application;

import io.finflow.core.domain.ChaosConfig;
import io.finflow.core.domain.ChaosMode;
import io.finflow.core.domain.CoreValidationException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChaosServiceTest {

    @Test
    void defaultConfig_onStartup_isNormalWithZeroDelay() {
        ChaosService service = new ChaosService(new SimpleMeterRegistry());

        ChaosConfig config = service.getConfig();
        assertThat(config.mode()).isEqualTo(ChaosMode.NORMAL);
        assertThat(config.delayMs()).isZero();
    }

    @Test
    void updateConfig_timeoutAfterDebitWithNullDelay_defaultsTo5000ms() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ChaosService service = new ChaosService(registry);

        ChaosConfig updated = service.updateConfig(ChaosMode.TIMEOUT_AFTER_DEBIT, null);

        assertThat(updated.mode()).isEqualTo(ChaosMode.TIMEOUT_AFTER_DEBIT);
        assertThat(updated.delayMs()).isEqualTo(5_000);
        assertThat(registry.get("finflow.core.chaos.mode").tag("mode", "TIMEOUT_AFTER_DEBIT").gauge().value())
                .isEqualTo(1.0);
        assertThat(registry.get("finflow.core.chaos.mode").tag("mode", "NORMAL").gauge().value())
                .isEqualTo(0.0);
    }

    @Test
    void updateConfig_delayOutOfRange_throwsValidationException() {
        ChaosService service = new ChaosService(new SimpleMeterRegistry());

        assertThatThrownBy(() -> service.updateConfig(ChaosMode.HIGH_LATENCY, 60_001))
                .isInstanceOf(CoreValidationException.class);
        assertThatThrownBy(() -> service.updateConfig(ChaosMode.HIGH_LATENCY, -1))
                .isInstanceOf(CoreValidationException.class);
    }
}
