package io.finflow.payment.infrastructure;

import io.finflow.payment.domain.IdempotencyKey;
import io.finflow.payment.domain.IdempotencyKeyId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, IdempotencyKeyId> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO idempotency_key (user_id, idem_key, request_hash, status, created_at, updated_at)
            VALUES (:userId, :idemKey, :requestHash, 'IN_PROGRESS', now(), now())
            ON CONFLICT (user_id, idem_key) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("userId") String userId,
            @Param("idemKey") UUID idemKey,
            @Param("requestHash") String requestHash
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE idempotency_key
            SET transfer_id = :transferId,
                updated_at = now()
            WHERE user_id = :userId
              AND idem_key = :idemKey
            """, nativeQuery = true)
    int bindTransferId(
            @Param("userId") String userId,
            @Param("idemKey") UUID idemKey,
            @Param("transferId") String transferId
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE idempotency_key
            SET status = 'COMPLETED',
                response_code = :responseCode,
                response_body = CAST(:responseBody AS jsonb),
                updated_at = now()
            WHERE user_id = :userId
              AND idem_key = :idemKey
            """, nativeQuery = true)
    int markCompleted(
            @Param("userId") String userId,
            @Param("idemKey") UUID idemKey,
            @Param("responseCode") int responseCode,
            @Param("responseBody") String responseBody
    );
}
