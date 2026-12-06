package io.finflow.payment.infrastructure;

import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.OutboxStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, String> {

    List<OutboxEvent> findByAggregateIdOrderByCreatedAtAsc(String aggregateId);

    long countByStatus(OutboxStatus status);

    /**
     * TX-Claim: Atomically claims up to batchSize NEW outbox events whose lease is null or expired
     * using FOR UPDATE SKIP LOCKED and extends locked_until by leaseSeconds.
     */
    @Query(value = """
            WITH due AS (
                SELECT id
                FROM outbox_event
                WHERE status = 'NEW'
                  AND (locked_until IS NULL OR locked_until <= now())
                ORDER BY created_at ASC, id ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
            )
            UPDATE outbox_event o
            SET locked_until = now() + make_interval(secs => :leaseSeconds)
            FROM due
            WHERE o.id = due.id
            RETURNING o.*
            """, nativeQuery = true)
    List<OutboxEvent> claimBatch(
            @Param("batchSize") int batchSize,
            @Param("leaseSeconds") int leaseSeconds
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE outbox_event
            SET status = 'SENT',
                sent_at = now(),
                locked_until = NULL,
                last_error = NULL
            WHERE id IN (:ids)
              AND status = 'NEW'
            """, nativeQuery = true)
    int markSent(@Param("ids") Collection<String> ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE outbox_event
            SET retry_count = retry_count + 1,
                locked_until = now() + make_interval(secs => :backoffSeconds),
                last_error = :lastError
            WHERE id = :id
              AND status = 'NEW'
            """, nativeQuery = true)
    int markFailed(
            @Param("id") String id,
            @Param("backoffSeconds") int backoffSeconds,
            @Param("lastError") String lastError
    );
}
