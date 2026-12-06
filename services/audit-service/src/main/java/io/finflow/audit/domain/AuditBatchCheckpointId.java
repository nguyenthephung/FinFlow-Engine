package io.finflow.audit.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class AuditBatchCheckpointId implements Serializable {

    @Column(name = "topic", length = 128, nullable = false, updatable = false)
    private String topic;

    @Column(name = "partition_id", nullable = false, updatable = false)
    private int partitionId;

    protected AuditBatchCheckpointId() {
    }

    public AuditBatchCheckpointId(String topic, int partitionId) {
        this.topic = topic;
        this.partitionId = partitionId;
    }

    public String getTopic() {
        return topic;
    }

    public int getPartitionId() {
        return partitionId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AuditBatchCheckpointId that)) {
            return false;
        }
        return partitionId == that.partitionId && Objects.equals(topic, that.topic);
    }

    @Override
    public int hashCode() {
        return Objects.hash(topic, partitionId);
    }
}
