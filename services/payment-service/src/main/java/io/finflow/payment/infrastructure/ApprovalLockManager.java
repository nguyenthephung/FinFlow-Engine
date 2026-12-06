package io.finflow.payment.infrastructure;

import io.finflow.payment.config.FinflowProperties;
import io.finflow.payment.config.RedissonClientHolder;
import io.finflow.payment.domain.ApprovalLockContentionException;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Distributed lock per approval ID using Redisson (strictly outside DB transactions).
 * Lock ordering is always finflow:lock:approval:{id} (outer) -> finflow:lock:account:{fromAccount} (inner)
 * to guarantee deadlock freedom.
 * Fail-open on Redis outages because PostgreSQL @Version + conditional UPDATE enforces single-winner correctness.
 */
@Component
public class ApprovalLockManager {

    private static final Logger log = LoggerFactory.getLogger(ApprovalLockManager.class);
    private static final String LOCK_KEY_PREFIX = "finflow:lock:approval:";

    private final RedissonClientHolder redissonClientHolder;
    private final long waitSeconds;
    private final long leaseSeconds;

    public ApprovalLockManager(RedissonClientHolder redissonClientHolder, FinflowProperties properties) {
        this.redissonClientHolder = redissonClientHolder;
        this.waitSeconds = properties.redis().lockWaitSeconds();
        this.leaseSeconds = properties.redis().lockLeaseSeconds();
    }

    public LockHandle acquire(String approvalId) {
        Optional<RedissonClient> clientOpt = redissonClientHolder.getClient();
        if (clientOpt.isEmpty()) {
            return LockHandle.NO_OP;
        }

        RLock lock = clientOpt.get().getLock(LOCK_KEY_PREFIX + approvalId);
        boolean acquired;
        try {
            acquired = lock.tryLock(waitSeconds, leaseSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while waiting for Redis approval lock approvalId={} — failing open", approvalId);
            return LockHandle.NO_OP;
        } catch (RuntimeException ex) {
            log.warn(
                    "Redis approval lock unavailable approvalId={} — failing open error={}",
                    approvalId,
                    ex.getMessage()
            );
            return LockHandle.NO_OP;
        }

        if (!acquired) {
            log.warn("Approval lock contention approvalId={} waitSeconds={}", approvalId, waitSeconds);
            throw new ApprovalLockContentionException(approvalId);
        }

        return () -> {
            try {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            } catch (RuntimeException ex) {
                log.warn(
                        "Failed to release Redis approval lock approvalId={} error={}",
                        approvalId,
                        ex.getMessage()
                );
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
