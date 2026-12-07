package io.finflow.payment.api;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/resilience")
public class ResilienceStatusController {

    private final CircuitBreaker coreTransferCircuitBreaker;
    private final Bulkhead coreTransferBulkhead;

    public ResilienceStatusController(
            CircuitBreaker coreTransferCircuitBreaker,
            Bulkhead coreTransferBulkhead
    ) {
        this.coreTransferCircuitBreaker = coreTransferCircuitBreaker;
        this.coreTransferBulkhead = coreTransferBulkhead;
    }

    @GetMapping("/status")
    public ResponseEntity<ResilienceStatusResponse> getStatus() {
        CircuitBreaker.Metrics cbMetrics = coreTransferCircuitBreaker.getMetrics();
        var cbConfig = coreTransferCircuitBreaker.getCircuitBreakerConfig();
        Bulkhead.Metrics bhMetrics = coreTransferBulkhead.getMetrics();

        float rawFailureRate = cbMetrics.getFailureRate();
        float normalizedFailureRate = rawFailureRate < 0 ? 0.0f : rawFailureRate;

        ResilienceStatusResponse response = new ResilienceStatusResponse(
                new ResilienceStatusResponse.CircuitBreakerStatus(
                        coreTransferCircuitBreaker.getName(),
                        coreTransferCircuitBreaker.getState().name(),
                        normalizedFailureRate,
                        cbMetrics.getNumberOfBufferedCalls(),
                        cbMetrics.getNumberOfFailedCalls(),
                        cbMetrics.getNumberOfNotPermittedCalls(),
                        cbConfig.getSlidingWindowSize(),
                        cbConfig.getFailureRateThreshold()
                ),
                new ResilienceStatusResponse.BulkheadStatus(
                        coreTransferBulkhead.getName(),
                        bhMetrics.getAvailableConcurrentCalls(),
                        bhMetrics.getMaxAllowedConcurrentCalls()
                ),
                Instant.now()
        );
        return ResponseEntity.ok(response);
    }
}
