package io.finflow.audit.application;

import io.finflow.audit.domain.AuditBatchCheckpoint;
import io.finflow.audit.domain.AuditBatchManifest;
import io.finflow.audit.domain.AuditHashChain;
import io.finflow.audit.infrastructure.AuditWormStorage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Cryptographic Audit Chain Verifier & Reader.
 * Reads directly from MinIO WORM storage (never trusts DB alone as proof of integrity)
 * and detects single-byte tampering, missing objects, offset gaps, corrupt JSON, and checkpoint drift.
 */
@Service
public class AuditVerificationService {

    private static final Logger log = LoggerFactory.getLogger(AuditVerificationService.class);

    private final AuditWormStorage wormStorage;
    private final AuditCheckpointTxService txService;
    private final MeterRegistry meterRegistry;

    public AuditVerificationService(
            AuditWormStorage wormStorage,
            AuditCheckpointTxService txService,
            MeterRegistry meterRegistry
    ) {
        this.wormStorage = wormStorage;
        this.txService = txService;
        this.meterRegistry = meterRegistry;
    }

    public AuditVerificationResult.AuditVerifyResponse verify(String topic, Integer partitionFilter) {
        String prefix = partitionFilter != null
                ? AuditHashChain.partitionPrefix(topic, partitionFilter)
                : AuditHashChain.topicPrefix(topic);

        List<String> storageKeys = wormStorage.listObjectKeys(prefix);
        Map<Integer, List<String>> storageByPartition = new TreeMap<>();
        for (String key : storageKeys) {
            Optional<AuditHashChain.ParsedObjectKey> parsed = AuditHashChain.parseObjectKey(key);
            if (parsed.isPresent() && parsed.get().topic().equals(topic)) {
                storageByPartition
                        .computeIfAbsent(parsed.get().partition(), k -> new ArrayList<>())
                        .add(key);
            }
        }

        List<AuditBatchManifest> manifests = txService.listManifests(topic, partitionFilter);
        Map<Integer, List<AuditBatchManifest>> manifestsByPartition = new TreeMap<>();
        for (AuditBatchManifest manifest : manifests) {
            manifestsByPartition
                    .computeIfAbsent(manifest.getPartitionId(), k -> new ArrayList<>())
                    .add(manifest);
        }

        List<AuditBatchCheckpoint> checkpoints = txService.listCheckpoints(topic);
        Map<Integer, AuditBatchCheckpoint> checkpointByPartition = new HashMap<>();
        for (AuditBatchCheckpoint cp : checkpoints) {
            if (partitionFilter == null || cp.getPartitionId() == partitionFilter) {
                checkpointByPartition.put(cp.getPartitionId(), cp);
            }
        }

        Set<Integer> allPartitions = new TreeSet<>();
        allPartitions.addAll(storageByPartition.keySet());
        allPartitions.addAll(manifestsByPartition.keySet());
        allPartitions.addAll(checkpointByPartition.keySet());

        List<AuditVerificationResult.PartitionVerifyReport> partitionReports = new ArrayList<>();
        int totalFilesVerified = 0;
        long totalRecordsVerified = 0L;
        boolean allValid = true;

        for (Integer partition : allPartitions) {
            AuditVerificationResult.PartitionVerifyReport report = verifyPartition(
                    partition,
                    storageByPartition.getOrDefault(partition, List.of()),
                    manifestsByPartition.getOrDefault(partition, List.of()),
                    checkpointByPartition.get(partition)
            );
            partitionReports.add(report);
            totalFilesVerified += report.filesVerified();
            totalRecordsVerified += report.recordsVerified();
            if (!"VALID".equals(report.status())) {
                allValid = false;
            }
        }

        String overallStatus = allValid ? "VALID" : "TAMPERED";
        Counter.builder("finflow.audit.verify.runs.total")
                .description("Total cryptographic audit verification runs")
                .tag("result", overallStatus)
                .register(meterRegistry)
                .increment();

        log.info(
                "Audit verification completed topic={} partition={} status={} files={} records={}",
                topic,
                partitionFilter,
                overallStatus,
                totalFilesVerified,
                totalRecordsVerified
        );

        return new AuditVerificationResult.AuditVerifyResponse(
                overallStatus,
                topic,
                Instant.now(),
                totalFilesVerified,
                totalRecordsVerified,
                partitionReports
        );
    }

    public AuditVerificationResult.AuditChainResponse getChain(
            String topic,
            Integer partitionFilter,
            String aggregateIdFilter,
            int limit
    ) {
        String prefix = partitionFilter != null
                ? AuditHashChain.partitionPrefix(topic, partitionFilter)
                : AuditHashChain.topicPrefix(topic);

        List<String> keys = wormStorage.listObjectKeys(prefix);
        List<AuditVerificationResult.AuditChainRecordView> collected = new ArrayList<>();

        for (String objectKey : keys) {
            Optional<AuditHashChain.ParsedObjectKey> parsedKey = AuditHashChain.parseObjectKey(objectKey);
            if (parsedKey.isEmpty()) {
                continue;
            }
            byte[] bytes = wormStorage.getObjectBytes(objectKey);
            String content = new String(bytes, StandardCharsets.UTF_8);
            for (String line : content.split("\n")) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    JsonNode root = AuditHashChain.canonicalMapper().readTree(line);
                    JsonNode recordNode = root.get("record");
                    if (recordNode == null) {
                        continue;
                    }
                    if (aggregateIdFilter != null && !aggregateIdFilter.isBlank()
                            && !matchesAggregateId(recordNode, aggregateIdFilter.trim())) {
                        continue;
                    }
                    long offset = recordNode.hasNonNull("kafkaOffset") ? recordNode.get("kafkaOffset").asLong() : -1L;
                    int partition = recordNode.hasNonNull("kafkaPartition")
                            ? recordNode.get("kafkaPartition").asInt()
                            : parsedKey.get().partition();
                    collected.add(new AuditVerificationResult.AuditChainRecordView(
                            objectKey,
                            offset,
                            partition,
                            root.hasNonNull("prevHash") ? root.get("prevHash").asString() : null,
                            root.hasNonNull("hash") ? root.get("hash").asString() : null,
                            recordNode
                    ));
                } catch (Exception ex) {
                    log.warn("Skipping corrupt JSONL line while reading chain objectKey={}", objectKey);
                }
            }
        }

        // Return up to the most recent `limit` matching records
        List<AuditVerificationResult.AuditChainRecordView> resultRecords = collected.size() <= limit
                ? collected
                : collected.subList(collected.size() - limit, collected.size());

        List<AuditVerificationResult.CheckpointSummary> checkpointSummaries = txService.listCheckpoints(topic).stream()
                .filter(cp -> partitionFilter == null || cp.getPartitionId() == partitionFilter)
                .map(cp -> new AuditVerificationResult.CheckpointSummary(
                        cp.getTopic(),
                        cp.getPartitionId(),
                        cp.getLastOffset(),
                        cp.getLastHash(),
                        cp.getLastObjectKey(),
                        cp.getTotalRecords(),
                        cp.getUpdatedAt()
                ))
                .toList();

        return new AuditVerificationResult.AuditChainResponse(
                topic,
                resultRecords.size(),
                resultRecords,
                checkpointSummaries
        );
    }

    private AuditVerificationResult.PartitionVerifyReport verifyPartition(
            int partition,
            List<String> storageKeys,
            List<AuditBatchManifest> manifests,
            AuditBatchCheckpoint checkpoint
    ) {
        List<AuditVerificationResult.VerifyError> errors = new ArrayList<>();
        Set<String> storageKeySet = new TreeSet<>(storageKeys);
        Map<String, AuditBatchManifest> manifestByKey = new LinkedHashMap<>();

        for (AuditBatchManifest manifest : manifests) {
            manifestByKey.put(manifest.getObjectKey(), manifest);
            if (!storageKeySet.contains(manifest.getObjectKey())) {
                errors.add(new AuditVerificationResult.VerifyError(
                        "MISSING_OBJECT",
                        manifest.getObjectKey(),
                        null,
                        manifest.getStartOffset(),
                        manifest.getLastHash(),
                        null,
                        "Manifest object is missing from MinIO WORM storage."
                ));
            }
        }

        List<String> sortedKeys = new ArrayList<>(storageKeys);
        Collections.sort(sortedKeys);

        String expectedPrevHash = AuditHashChain.GENESIS_HASH;
        Long previousEndOffset = null;
        int filesVerified = 0;
        long recordsVerified = 0L;

        for (String objectKey : sortedKeys) {
            Optional<AuditHashChain.ParsedObjectKey> parsedKeyOpt = AuditHashChain.parseObjectKey(objectKey);
            if (parsedKeyOpt.isEmpty()) {
                continue;
            }
            AuditHashChain.ParsedObjectKey parsedKey = parsedKeyOpt.get();

            if (previousEndOffset != null && parsedKey.startOffset() != previousEndOffset + 1) {
                errors.add(new AuditVerificationResult.VerifyError(
                        "OFFSET_GAP",
                        objectKey,
                        null,
                        parsedKey.startOffset(),
                        null,
                        null,
                        "Expected startOffset=" + (previousEndOffset + 1)
                                + " but found startOffset=" + parsedKey.startOffset()
                ));
            }

            byte[] fileBytes = wormStorage.getObjectBytes(objectKey);
            filesVerified++;

            AuditBatchManifest manifest = manifestByKey.get(objectKey);
            if (manifest != null) {
                String actualFileSha = AuditHashChain.sha256Hex(fileBytes);
                if (!manifest.getFileSha256().equalsIgnoreCase(actualFileSha)) {
                    errors.add(new AuditVerificationResult.VerifyError(
                            "FILE_SHA256_MISMATCH",
                            objectKey,
                            null,
                            parsedKey.startOffset(),
                            manifest.getFileSha256(),
                            actualFileSha,
                            "Stored file SHA-256 does not match manifest checksum."
                    ));
                }
            }

            String content = new String(fileBytes, StandardCharsets.UTF_8);
            String[] lines = content.split("\n");
            int lineNumber = 0;
            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                lineNumber++;
                JsonNode root;
                try {
                    root = AuditHashChain.canonicalMapper().readTree(line);
                } catch (Exception ex) {
                    errors.add(new AuditVerificationResult.VerifyError(
                            "CORRUPT_JSON",
                            objectKey,
                            lineNumber,
                            null,
                            expectedPrevHash,
                            null,
                            "Line is not valid JSON."
                    ));
                    continue;
                }

                String storedPrevHash = root.hasNonNull("prevHash") ? root.get("prevHash").asString() : null;
                String storedHash = root.hasNonNull("hash") ? root.get("hash").asString() : null;
                JsonNode recordNode = root.get("record");
                Long offset = (recordNode != null && recordNode.hasNonNull("kafkaOffset"))
                        ? recordNode.get("kafkaOffset").asLong()
                        : null;

                if (recordNode == null || storedPrevHash == null || storedHash == null) {
                    errors.add(new AuditVerificationResult.VerifyError(
                            "CORRUPT_JSON",
                            objectKey,
                            lineNumber,
                            offset,
                            expectedPrevHash,
                            storedHash,
                            "Missing required fields (prevHash, hash, or record)."
                    ));
                    continue;
                }

                if (!expectedPrevHash.equalsIgnoreCase(storedPrevHash)) {
                    errors.add(new AuditVerificationResult.VerifyError(
                            "PREV_HASH_MISMATCH",
                            objectKey,
                            lineNumber,
                            offset,
                            expectedPrevHash,
                            storedPrevHash,
                            "Chain linkage broken: prevHash does not match previous record hash."
                    ));
                }

                String computedHash = AuditHashChain.computeRecordHash(storedPrevHash, recordNode);
                if (!computedHash.equalsIgnoreCase(storedHash)) {
                    errors.add(new AuditVerificationResult.VerifyError(
                            "HASH_MISMATCH",
                            objectKey,
                            lineNumber,
                            offset,
                            computedHash,
                            storedHash,
                            "Computed SHA-256 does not match stored hash — record or payload was modified."
                    ));
                }

                expectedPrevHash = computedHash;
                recordsVerified++;
            }

            previousEndOffset = parsedKey.endOffset();
        }

        if (checkpoint != null && !checkpoint.getLastHash().equalsIgnoreCase(expectedPrevHash)) {
            errors.add(new AuditVerificationResult.VerifyError(
                    "CHECKPOINT_HASH_MISMATCH",
                    checkpoint.getLastObjectKey(),
                    null,
                    checkpoint.getLastOffset(),
                    checkpoint.getLastHash(),
                    expectedPrevHash,
                    "Final computed chain head hash does not match audit_batch_checkpoint.last_hash."
            ));
        }

        boolean valid = errors.isEmpty();
        return new AuditVerificationResult.PartitionVerifyReport(
                partition,
                valid ? "VALID" : "TAMPERED",
                filesVerified,
                recordsVerified,
                valid ? expectedPrevHash : null,
                errors
        );
    }

    private boolean matchesAggregateId(JsonNode recordNode, String aggregateIdFilter) {
        JsonNode payload = recordNode.get("payload");
        if (payload == null) {
            return false;
        }
        for (String field : List.of("aggregateId", "transferId", "approvalId")) {
            if (payload.hasNonNull(field) && aggregateIdFilter.equals(payload.get(field).asString())) {
                return true;
            }
        }
        return false;
    }
}
