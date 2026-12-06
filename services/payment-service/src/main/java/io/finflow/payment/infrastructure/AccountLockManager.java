package io.finflow.payment.infrastructure;

import io.finflow.payment.config.FinflowProperties;
import io.finflow.payment.config.RedissonClientHolder;
import io.finflow.payment.domain.AccountLockContentionException;
import io.finflow.payment.domain.AccountMasker;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Distributed lock per source account using Redisson (outside DB transactions).
 * Fail-open on Redis outages because mock-core-esb is the Source of Truth for balance safety.
 */
@Component
public class AccountLockManager {

    private static final Logger log = LoggerFactory.getLogger(AccountLockManager.class);
    private static final String LOCK_KEY_PREFIX = "finflow:lock:account:";

    private final RedissonClientHolder redissonClientHolder;
    private final long waitSeconds;
    private final long leaseSeconds;

    public AccountLockManager(RedissonClientHolder redissonClientHolder, FinflowProperties properties) {
        this.redissonClientHolder = redissonClientHolder;
        this.waitSeconds = properties.redis().lockWaitSeconds();
        this.leaseSeconds = properties.redis().lockLeaseSeconds();
    }

    public LockHandle acquire(String fromAccount) {
        Optional<RedissonClient> clientOpt = redissonClientHolder.getClient();
        if (clientOpt.isEmpty()) {
            return LockHandle.NO_OP;
        }

        String masked = AccountMasker.mask(fromAccount);
        RLock lock = clientOpt.get().getLock(LOCK_KEY_PREFIX + fromAccount);
        boolean acquired;
        try {
            acquired = lock.tryLock(waitSeconds, leaseSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while waiting for Redis lock account={} — failing open", masked);
            return LockHandle.NO_OP;
        } catch (RuntimeException ex) {
            log.warn("Redis lock unavailable for account={} — failing open error={}", masked, ex.getMessage());
            return LockHandle.NO_OP;
        }

        if (!acquired) {
            log.warn("Account lock contention account={} waitSeconds={}", masked, waitSeconds);
            throw new AccountLockContentionException(masked);
        }

        return () -> {
            try {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            } catch (RuntimeException ex) {
                log.warn("Failed to release Redis lock account={} error={}", masked, ex.getMessage());
            }
        };
    }

    @FunctionalInterface
    public interface LockHandle extends AutoCloseable {
        LockHandle NO_OP = () -> {};

        @Override
        void close();
    }
}
