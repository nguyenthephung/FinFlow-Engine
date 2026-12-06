package io.finflow.audit.infrastructure;

import io.finflow.audit.domain.AuditBatchCheckpoint;
import io.finflow.audit.domain.AuditBatchCheckpointId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface AuditBatchCheckpointRepository
        extends JpaRepository<AuditBatchCheckpoint, AuditBatchCheckpointId> {

    List<AuditBatchCheckpoint> findByIdTopicOrderByIdPartitionIdAsc(String topic);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO audit_batch_checkpoint (
                topic, partition_id, last_offset, last_hash, last_object_key,
                total_records, version, updated_at
            )
            VALUES (
                :topic, :partitionId, :lastOffset, :lastHash, :lastObjectKey,
                :batchSize, 0, now()
            )
            ON CONFLICT (topic, partition_id) DO UPDATE
            SET last_offset     = EXCLUDED.last_offset,
                last_hash       = EXCLUDED.last_hash,
                last_object_key = EXCLUDED.last_object_key,
                total_records   = audit_batch_checkpoint.total_records + EXCLUDED.total_records,
                version         = audit_batch_checkpoint.version + 1,
                updated_at      = now()
            WHERE audit_batch_checkpoint.last_offset < EXCLUDED.last_offset
            """, nativeQuery = true)
    int upsertCheckpoint(
            @Param("topic") String topic,
            @Param("partitionId") int partitionId,
            @Param("lastOffset") long lastOffset,
            @Param("lastHash") String lastHash,
            @Param("lastObjectKey") String lastObjectKey,
            @Param("batchSize") long batchSize
    );
}
