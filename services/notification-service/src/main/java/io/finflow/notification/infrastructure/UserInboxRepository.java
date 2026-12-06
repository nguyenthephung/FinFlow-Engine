package io.finflow.notification.infrastructure;

import io.finflow.notification.domain.UserInbox;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface UserInboxRepository extends JpaRepository<UserInbox, String> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO user_inbox (
                id, user_id, event_id, transfer_id, event_type,
                title, body, trace_id, created_at
            )
            VALUES (
                :id, :userId, :eventId, :transferId, :eventType,
                :title, :body, :traceId, :createdAt
            )
            ON CONFLICT (event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("eventId") String eventId,
            @Param("transferId") String transferId,
            @Param("eventType") String eventType,
            @Param("title") String title,
            @Param("body") String body,
            @Param("traceId") String traceId,
            @Param("createdAt") Instant createdAt
    );

    Optional<UserInbox> findByEventId(String eventId);

    Page<UserInbox> findByUserIdOrderByIdDesc(String userId, Pageable pageable);

    Page<UserInbox> findByUserIdAndReadAtIsNullOrderByIdDesc(String userId, Pageable pageable);

    long countByUserIdAndReadAtIsNull(String userId);

    Optional<UserInbox> findByIdAndUserId(String id, String userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE user_inbox
            SET read_at = COALESCE(read_at, now())
            WHERE id = :id
              AND user_id = :userId
            """, nativeQuery = true)
    int markRead(@Param("id") String id, @Param("userId") String userId);
}
