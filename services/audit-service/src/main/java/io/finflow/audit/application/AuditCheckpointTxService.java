package io.finflow.audit.application;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.audit.domain.AuditBatchCheckpoint;
import io.finflow.audit.domain.AuditBatchCheckpointId;
import io.finflow.audit.domain.AuditBatchManifest;
import io.finflow.audit.infrastructure.AuditBatchCheckpointRepository;
import io.finflow.audit.infrastructure.AuditBatchManifestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Short DB transaction boundaries for audit-service (TX-Read and TX-Commit).
 * NEVER performs MinIO/S3 uploads or downloads inside any @Transactional method.
 */
@Service
public class AuditCheckpointTxService {

    private final AuditBatchCheckpointRepository checkpointRepository;
    private final AuditBatchManifestRepository manifestRepository;

    public AuditCheckpointTxService(
            AuditBatchCheckpointRepository checkpointRepository,
            AuditBatchManifestRepository manifestRepository
    ) {
        this.checkpointRepository = checkpointRepository;
        this.manifestRepository = manifestRepository;
    }

    @Transactional(readOnly = true)
    public AuditBatchCheckpoint readCheckpoint(String topic, int partitionId) {
        return checkpointRepository.findById(new AuditBatchCheckpointId(topic, partitionId))
                .orElseGet(() -> AuditBatchCheckpoint.genesis(topic, partitionId));
    }

    @Transactional
    public void commitBatchCheckpoint(
            String topic,
            int partitionId,
            long startOffset,
            long endOffset,
            String objectKey,
            String firstPrevHash,
            String lastHash,
            String fileSha256,
            int recordCount
    ) {
        checkpointRepository.upsertCheckpoint(
                topic,
                partitionId,
                endOffset,
                lastHash,
                objectKey,
                recordCount
        );
        manifestRepository.insertIfAbsent(
                UlidCreator.getMonotonicUlid().toString(),
                topic,
                partitionId,
                startOffset,
                endOffset,
                objectKey,
                firstPrevHash,
                lastHash,
                fileSha256,
                recordCount
        );
    }

    @Transactional(readOnly = true)
    public List<AuditBatchCheckpoint> listCheckpoints(String topic) {
        return checkpointRepository.findByIdTopicOrderByIdPartitionIdAsc(topic);
    }

    @Transactional(readOnly = true)
    public List<AuditBatchManifest> listManifests(String topic, Integer partitionId) {
        if (partitionId != null) {
            return manifestRepository.findByTopicAndPartitionIdOrderByStartOffsetAsc(topic, partitionId);
        }
        return manifestRepository.findByTopicOrderByPartitionIdAscStartOffsetAsc(topic);
    }
}
