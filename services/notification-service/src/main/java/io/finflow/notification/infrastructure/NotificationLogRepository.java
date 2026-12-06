package io.finflow.notification.infrastructure;

import io.finflow.notification.domain.NotificationLog;
import io.finflow.notification.domain.NotificationLogId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface NotificationLogRepository extends JpaRepository<NotificationLog, NotificationLogId> {

    List<NotificationLog> findByIdEventIdOrderByIdChannelAsc(String eventId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO notification_log (event_id, channel, status, attempts, created_at, updated_at)
            VALUES (:eventId, :channel, 'PROCESSING', 1, now(), now())
            ON CONFLICT (event_id, channel) DO NOTHING
            """, nativeQuery = true)
    int insertProcessingIfAbsent(
            @Param("eventId") String eventId,
            @Param("channel") String channel
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE notification_log
            SET status = 'PROCESSING',
                attempts = attempts + 1,
                updated_at = now()
            WHERE event_id = :eventId
              AND channel = :channel
              AND status = 'FAILED'
            """, nativeQuery = true)
    int reclaimFailed(
            @Param("eventId") String eventId,
            @Param("channel") String channel
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE notification_log
            SET status = 'SENT',
                sent_at = now(),
                last_error = NULL,
                updated_at = now()
            WHERE event_id = :eventId
              AND channel = :channel
            """, nativeQuery = true)
    int markSent(
            @Param("eventId") String eventId,
            @Param("channel") String channel
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE notification_log
            SET status = 'FAILED',
                last_error = :lastError,
                updated_at = now()
            WHERE event_id = :eventId
              AND channel = :channel
              AND status <> 'SENT'
            """, nativeQuery = true)
    int markFailed(
            @Param("eventId") String eventId,
            @Param("channel") String channel,
            @Param("lastError") String lastError
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE notification_log
            SET status = 'DLT',
                last_error = :lastError,
                updated_at = now()
            WHERE event_id = :eventId
              AND channel = :channel
              AND status <> 'SENT'
            """, nativeQuery = true)
    int markDlt(
            @Param("eventId") String eventId,
            @Param("channel") String channel,
            @Param("lastError") String lastError
    );
}
