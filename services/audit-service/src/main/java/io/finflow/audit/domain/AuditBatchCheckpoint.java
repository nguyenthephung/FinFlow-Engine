package io.finflow.audit.domain;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "audit_batch_checkpoint")
public class AuditBatchCheckpoint {

    @EmbeddedId
    private AuditBatchCheckpointId id;

    @Column(name = "last_offset", nullable = false)
    private long lastOffset;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "last_hash", length = 64, nullable = false)
    private String lastHash;

    @Column(name = "last_object_key", length = 255)
    private String lastObjectKey;

    @Column(name = "total_records", nullable = false)
    private long totalRecords;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AuditBatchCheckpoint() {
    }

    public static AuditBatchCheckpoint genesis(String topic, int partitionId) {
        AuditBatchCheckpoint cp = new AuditBatchCheckpoint();
        cp.id = new AuditBatchCheckpointId(topic, partitionId);
        cp.lastOffset = -1L;
        cp.lastHash = AuditHashChain.GENESIS_HASH;
        cp.totalRecords = 0L;
        cp.version = 0L;
        cp.updatedAt = Instant.now();
        return cp;
    }

    public AuditBatchCheckpointId getId() {
        return id;
    }

    public String getTopic() {
        return id != null ? id.getTopic() : null;
    }

    public int getPartitionId() {
        return id != null ? id.getPartitionId() : 0;
    }

    public long getLastOffset() {
        return lastOffset;
    }

    public String getLastHash() {
        return lastHash;
    }

    public String getLastObjectKey() {
        return lastObjectKey;
    }

    public long getTotalRecords() {
        return totalRecords;
    }

    public long getVersion() {
        return version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
