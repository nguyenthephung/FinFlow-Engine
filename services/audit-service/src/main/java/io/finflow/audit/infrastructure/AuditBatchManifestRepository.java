package io.finflow.audit.infrastructure;

import io.finflow.audit.domain.AuditBatchManifest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface AuditBatchManifestRepository extends JpaRepository<AuditBatchManifest, String> {

    List<AuditBatchManifest> findByTopicOrderByPartitionIdAscStartOffsetAsc(String topic);

    List<AuditBatchManifest> findByTopicAndPartitionIdOrderByStartOffsetAsc(String topic, int partitionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO audit_batch_manifest (
                id, topic, partition_id, start_offset, end_offset,
                object_key, first_prev_hash, last_hash, file_sha256,
                record_count, created_at
            )
            VALUES (
                :id, :topic, :partitionId, :startOffset, :endOffset,
                :objectKey, :firstPrevHash, :lastHash, :fileSha256,
                :recordCount, now()
            )
            ON CONFLICT (object_key) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") String id,
            @Param("topic") String topic,
            @Param("partitionId") int partitionId,
            @Param("startOffset") long startOffset,
            @Param("endOffset") long endOffset,
            @Param("objectKey") String objectKey,
            @Param("firstPrevHash") String firstPrevHash,
            @Param("lastHash") String lastHash,
            @Param("fileSha256") String fileSha256,
            @Param("recordCount") int recordCount
    );
}
