package io.finflow.payment.config;

import jakarta.annotation.PreDestroy;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Pure Spring Boot 4.2 Redisson client holder with fail-open initialization:
 * if Redis is unavailable, payment-service still starts and relies on mock-core-esb as Source of Truth.
 */
@Component
public class RedissonClientHolder {

    private static final Logger log = LoggerFactory.getLogger(RedissonClientHolder.class);

    private final RedissonClient client;

    public RedissonClientHolder(FinflowProperties properties) {
        FinflowProperties.RedisProperties redis = properties.redis();
        if (!redis.enabled()) {
            log.info("Redisson distributed lock disabled via configuration");
            this.client = null;
            return;
        }
        RedissonClient created = null;
        try {
            Config config = new Config();
            config.useSingleServer()
                    .setAddress(redis.address())
                    .setConnectTimeout(1_000)
                    .setTimeout(1_500)
                    .setRetryAttempts(1)
                    .setRetryInterval(200)
                    .setConnectionMinimumIdleSize(2)
                    .setConnectionPoolSize(16);
            created = Redisson.create(config);
            log.info("Redisson client connected address={}", redis.address());
        } catch (RuntimeException ex) {
            log.warn("Redisson unavailable at startup (fail-open for contention lock) address={} error={}",
                    redis.address(), ex.getMessage());
        }
        this.client = created;
    }

    public Optional<RedissonClient> getClient() {
        return Optional.ofNullable(client);
    }

    @PreDestroy
    public void shutdown() {
        if (client != null && !client.isShutdown()) {
            client.shutdown();
        }
    }
}
