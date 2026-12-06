package io.finflow.audit.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "audit_batch_manifest")
public class AuditBatchManifest {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 26, nullable = false, updatable = false)
    private String id;

    @Column(name = "topic", length = 128, nullable = false, updatable = false)
    private String topic;

    @Column(name = "partition_id", nullable = false, updatable = false)
    private int partitionId;

    @Column(name = "start_offset", nullable = false, updatable = false)
    private long startOffset;

    @Column(name = "end_offset", nullable = false, updatable = false)
    private long endOffset;

    @Column(name = "object_key", length = 255, nullable = false, unique = true, updatable = false)
    private String objectKey;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "first_prev_hash", length = 64, nullable = false, updatable = false)
    private String firstPrevHash;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "last_hash", length = 64, nullable = false, updatable = false)
    private String lastHash;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "file_sha256", length = 64, nullable = false, updatable = false)
    private String fileSha256;

    @Column(name = "record_count", nullable = false, updatable = false)
    private int recordCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditBatchManifest() {
    }

    public String getId() {
        return id;
    }

    public String getTopic() {
        return topic;
    }

    public int getPartitionId() {
        return partitionId;
    }

    public long getStartOffset() {
        return startOffset;
    }

    public long getEndOffset() {
        return endOffset;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public String getFirstPrevHash() {
        return firstPrevHash;
    }

    public String getLastHash() {
        return lastHash;
    }

    public String getFileSha256() {
        return fileSha256;
    }

    public int getRecordCount() {
        return recordCount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
