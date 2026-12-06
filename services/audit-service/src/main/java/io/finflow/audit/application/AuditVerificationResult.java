package io.finflow.audit.application;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

public final class AuditVerificationResult {

    private AuditVerificationResult() {
    }

    public record AuditVerifyResponse(
            String status,
            String topic,
            Instant verifiedAt,
            int totalFilesVerified,
            long totalRecordsVerified,
            List<PartitionVerifyReport> partitions
    ) {
    }

    public record PartitionVerifyReport(
            int partition,
            String status,
            int filesVerified,
            long recordsVerified,
            String headHash,
            List<VerifyError> errors
    ) {
    }

    public record VerifyError(
            String errorType,
            String objectKey,
            Integer lineNumber,
            Long offset,
            String expectedHash,
            String actualHash,
            String detail
    ) {
    }

    public record AuditChainResponse(
            String topic,
            int count,
            List<AuditChainRecordView> records,
            List<CheckpointSummary> checkpoints
    ) {
    }

    public record AuditChainRecordView(
            String objectKey,
            long offset,
            int partition,
            String prevHash,
            String hash,
            JsonNode record
    ) {
    }

    public record CheckpointSummary(
            String topic,
            int partition,
            long lastOffset,
            String lastHash,
            String lastObjectKey,
            long totalRecords,
            Instant updatedAt
    ) {
    }
}
