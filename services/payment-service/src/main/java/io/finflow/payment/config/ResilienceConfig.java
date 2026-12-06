package io.finflow.payment.config;

import io.finflow.payment.domain.CoreBusinessRejectedException;
import io.finflow.payment.domain.CoreTimeoutException;
import io.finflow.payment.domain.CoreTxnNotFoundException;
import io.finflow.payment.domain.CoreUnavailableException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.micrometer.tagged.TaggedBulkheadMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
@EnableConfigurationProperties({FinflowProperties.class, OutboxProperties.class, EodReconProperties.class})
public class ResilienceConfig {

    public static final String CORE_TRANSFER_RESILIENCE_NAME = "coreTransfer";
    public static final String CORE_INQUIRY_RETRY_NAME = "coreInquiry";

    @Bean
    public CircuitBreakerRegistry circuitBreakerRegistry(
            FinflowProperties properties,
            MeterRegistry meterRegistry
    ) {
        FinflowProperties.CircuitBreakerProperties cb = properties.resilience().circuitBreaker();
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(cb.slidingWindowSize())
                .minimumNumberOfCalls(cb.minimumNumberOfCalls())
                .failureRateThreshold(cb.failureRateThreshold())
                .waitDurationInOpenState(Duration.ofSeconds(cb.waitDurationInOpenStateSeconds()))
                .permittedNumberOfCallsInHalfOpenState(cb.permittedNumberOfCallsInHalfOpenState())
                .recordExceptions(CoreUnavailableException.class, CoreTimeoutException.class)
                .ignoreExceptions(CoreBusinessRejectedException.class)
                .build();

        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(config);
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meterRegistry);
        return registry;
    }

    @Bean
    public CircuitBreaker coreTransferCircuitBreaker(CircuitBreakerRegistry registry) {
        return registry.circuitBreaker(CORE_TRANSFER_RESILIENCE_NAME);
    }

    @Bean
    public BulkheadRegistry bulkheadRegistry(
            FinflowProperties properties,
            MeterRegistry meterRegistry
    ) {
        FinflowProperties.BulkheadProperties bh = properties.resilience().bulkhead();
        BulkheadConfig config = BulkheadConfig.custom()
                .maxConcurrentCalls(bh.maxConcurrentCalls())
                .maxWaitDuration(Duration.ofMillis(bh.maxWaitDurationMs()))
                .build();

        BulkheadRegistry registry = BulkheadRegistry.of(config);
        TaggedBulkheadMetrics.ofBulkheadRegistry(registry).bindTo(meterRegistry);
        return registry;
    }

    @Bean
    public Bulkhead coreTransferBulkhead(BulkheadRegistry registry) {
        return registry.bulkhead(CORE_TRANSFER_RESILIENCE_NAME);
    }

    @Bean
    public RetryRegistry retryRegistry(
            FinflowProperties properties,
            MeterRegistry meterRegistry
    ) {
        FinflowProperties.InquiryRetryProperties retryProps = properties.reconciler().retry();
        IntervalFunction intervalFunction = IntervalFunction.ofExponentialRandomBackoff(
                Duration.ofMillis(retryProps.initialIntervalMs()),
                retryProps.multiplier(),
                retryProps.randomizationFactor()
        );
        RetryConfig config = RetryConfig.custom()
                .maxAttempts(retryProps.maxAttempts())
                .intervalFunction(intervalFunction)
                .retryExceptions(CoreUnavailableException.class, CoreTimeoutException.class)
                .ignoreExceptions(CoreTxnNotFoundException.class)
                .build();

        RetryRegistry registry = RetryRegistry.of(config);
        TaggedRetryMetrics.ofRetryRegistry(registry).bindTo(meterRegistry);
        return registry;
    }

    @Bean
    public Retry coreInquiryRetry(RetryRegistry registry) {
        return registry.retry(CORE_INQUIRY_RETRY_NAME);
    }
}
