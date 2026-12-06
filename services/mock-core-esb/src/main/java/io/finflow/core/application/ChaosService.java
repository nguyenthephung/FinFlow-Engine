package io.finflow.core.application;

import io.finflow.core.domain.ChaosConfig;
import io.finflow.core.domain.ChaosMode;
import io.finflow.core.domain.CoreValidationException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class ChaosService {

    private static final Logger log = LoggerFactory.getLogger(ChaosService.class);
    private static final int DEFAULT_TIMEOUT_AFTER_DEBIT_DELAY_MS = 5_000;
    private static final int MAX_DELAY_MS = 60_000;

    private final AtomicReference<ChaosConfig> configRef = new AtomicReference<>(ChaosConfig.normal());

    public ChaosService(MeterRegistry meterRegistry) {
        for (ChaosMode mode : ChaosMode.values()) {
            Gauge.builder("finflow.core.chaos.mode", configRef, ref -> ref.get().mode() == mode ? 1.0 : 0.0)
                    .description("Active chaos mode in mock-core-esb (1 = active, 0 = inactive)")
                    .tag("mode", mode.name())
                    .register(meterRegistry);
        }
    }

    public ChaosConfig getConfig() {
        return configRef.get();
    }

    public ChaosConfig updateConfig(ChaosMode mode, Integer requestedDelayMs) {
        if (mode == null) {
            throw new CoreValidationException("Chaos mode must not be null");
        }
        int effectiveDelayMs = resolveDelayMs(mode, requestedDelayMs);
        ChaosConfig updated = new ChaosConfig(mode, effectiveDelayMs, Instant.now());
        configRef.set(updated);
        log.info("Chaos config updated mode={} delayMs={}", updated.mode(), updated.delayMs());
        return updated;
    }

    public void reset() {
        updateConfig(ChaosMode.NORMAL, 0);
    }

    public void sleep(int delayMs) {
        if (delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Chaos delay interrupted after partial sleep targetDelayMs={}", delayMs);
        }
    }

    private int resolveDelayMs(ChaosMode mode, Integer requestedDelayMs) {
        if (mode == ChaosMode.NORMAL || mode == ChaosMode.CORE_DOWN) {
            if (requestedDelayMs != null && (requestedDelayMs < 0 || requestedDelayMs > MAX_DELAY_MS)) {
                throw new CoreValidationException("delayMs must be between 0 and " + MAX_DELAY_MS);
            }
            return 0;
        }
        int delay = requestedDelayMs != null
                ? requestedDelayMs
                : (mode == ChaosMode.TIMEOUT_AFTER_DEBIT ? DEFAULT_TIMEOUT_AFTER_DEBIT_DELAY_MS : 0);
        if (delay < 0 || delay > MAX_DELAY_MS) {
            throw new CoreValidationException("delayMs must be between 0 and " + MAX_DELAY_MS);
        }
        return delay;
    }
}
