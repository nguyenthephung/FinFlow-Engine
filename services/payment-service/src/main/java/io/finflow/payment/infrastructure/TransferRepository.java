package io.finflow.payment.infrastructure;

import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface TransferRepository extends JpaRepository<Transfer, String> {

    /**
     * Optimistic-lock + state-guarded transition update.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE transfer
            SET status = :targetStatus,
                core_txn_id = :coreTxnId,
                fail_code = :failCode,
                next_check_at = :nextCheckAt,
                version = version + 1,
                updated_at = now()
            WHERE id = :id
              AND status = :expectedStatus
              AND version = :expectedVersion
            """, nativeQuery = true)
    int transitionStatus(
            @Param("id") String id,
            @Param("expectedStatus") String expectedStatus,
            @Param("expectedVersion") long expectedVersion,
            @Param("targetStatus") String targetStatus,
            @Param("coreTxnId") String coreTxnId,
            @Param("failCode") String failCode,
            @Param("nextCheckAt") Instant nextCheckAt
    );

    /**
     * Atomically claims due PENDING_VERIFY and stale PROCESSING transfers using FOR UPDATE SKIP LOCKED
     * and extends their lease (next_check_at) so locks & DB connections are released before Core HTTP inquiry.
     */
    @Query(value = """
            WITH due AS (
                SELECT id
                FROM transfer
                WHERE status IN ('PENDING_VERIFY', 'PROCESSING')
                  AND next_check_at <= now()
                ORDER BY next_check_at ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
            )
            UPDATE transfer t
            SET next_check_at = now() + make_interval(secs => :leaseSeconds),
                version = t.version + 1,
                updated_at = now()
            FROM due
            WHERE t.id = due.id
            RETURNING t.*
            """, nativeQuery = true)
    List<Transfer> claimDueTransfers(
            @Param("batchSize") int batchSize,
            @Param("leaseSeconds") int leaseSeconds
    );

    /**
     * Optimistic-lock + state-guarded update for Reconciler TX-Finalize (also updates check_attempts).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE transfer
            SET status = :targetStatus,
                core_txn_id = :coreTxnId,
                fail_code = :failCode,
                check_attempts = :checkAttempts,
                next_check_at = :nextCheckAt,
                version = version + 1,
                updated_at = now()
            WHERE id = :id
              AND status = :expectedStatus
              AND version = :expectedVersion
            """, nativeQuery = true)
    int reconcileTransition(
            @Param("id") String id,
            @Param("expectedStatus") String expectedStatus,
            @Param("expectedVersion") long expectedVersion,
            @Param("targetStatus") String targetStatus,
            @Param("coreTxnId") String coreTxnId,
            @Param("failCode") String failCode,
            @Param("checkAttempts") int checkAttempts,
            @Param("nextCheckAt") Instant nextCheckAt
    );

    Page<Transfer> findByStatusOrderByUpdatedAtDesc(TransferStatus status, Pageable pageable);

    List<Transfer> findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtAscIdAsc(
            Instant startInclusive,
            Instant endExclusive
    );
}
