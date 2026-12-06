package io.finflow.audit.application;

import io.finflow.audit.config.KafkaTraceContext;
import io.finflow.audit.config.TraceContextFilter;
import io.finflow.audit.domain.AuditBatchCheckpoint;
import io.finflow.audit.domain.AuditHashChain;
import io.finflow.audit.infrastructure.AuditWormStorage;
import io.finflow.audit.infrastructure.MinioAuditWormStorage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Consumes Kafka audit.events batches and writes SHA-256 hash-chained .jsonl files to MinIO WORM.
 * NEVER @Transactional — DB transactions are strictly short reads/writes in AuditCheckpointTxService.
 */
@Service
public class AuditBatchWriterService {

    private static final Logger log = LoggerFactory.getLogger(AuditBatchWriterService.class);

    private final AuditCheckpointTxService txService;
    private final AuditWormStorage wormStorage;
    private final MeterRegistry meterRegistry;

    public AuditBatchWriterService(
            AuditCheckpointTxService txService,
            AuditWormStorage wormStorage,
            MeterRegistry meterRegistry
    ) {
        this.txService = txService;
        this.wormStorage = wormStorage;
        this.meterRegistry = meterRegistry;
    }

    public void processBatch(List<ConsumerRecord<String, String>> records) {
        if (records == null || records.isEmpty()) {
            return;
        }

        Map<TopicPartitionKey, List<ConsumerRecord<String, String>>> grouped = records.stream()
                .collect(Collectors.groupingBy(
                        r -> new TopicPartitionKey(r.topic(), r.partition()),
                        LinkedHashMap::new,
                        Collectors.toList()
                ));

        for (Map.Entry<TopicPartitionKey, List<ConsumerRecord<String, String>>> entry : grouped.entrySet()) {
            TopicPartitionKey tp = entry.getKey();
            List<ConsumerRecord<String, String>> sorted = entry.getValue().stream()
                    .sorted(Comparator.comparingLong(ConsumerRecord::offset))
                    .toList();
            processPartitionBatch(tp.topic(), tp.partition(), sorted);
        }
    }

    private void processPartitionBatch(String topic, int partition, List<ConsumerRecord<String, String>> sortedRecords) {
        // Step 1 (Short TX-Read): Read checkpoint and filter already-committed offsets (idempotent on redelivery)
        AuditBatchCheckpoint checkpoint = txService.readCheckpoint(topic, partition);
        long lastCommittedOffset = checkpoint.getLastOffset();

        List<ConsumerRecord<String, String>> pending = sortedRecords.stream()
                .filter(r -> r.offset() > lastCommittedOffset)
                .toList();
        if (pending.isEmpty()) {
            log.debug(
                    "Skipped already-checkpointed audit batch topic={} partition={} lastOffset={}",
                    topic,
                    partition,
                    lastCommittedOffset
            );
            return;
        }

        // Step 2 (Outside TX): Compute deterministic SHA-256 hash chain in-memory and build NDJSON
        long startOffset = pending.getFirst().offset();
        long endOffset = pending.getLast().offset();
        String firstPrevHash = checkpoint.getLastHash();
        String prevHash = firstPrevHash;
        String firstHash = null;

        StringBuilder ndjson = new StringBuilder();
        for (ConsumerRecord<String, String> record : pending) {
            try (KafkaTraceContext.Scope ignored = KafkaTraceContext.bind(record)) {
                ObjectNode recordNode = buildCanonicalRecordNode(record);
                String currentHash = AuditHashChain.computeRecordHash(prevHash, recordNode);
                if (firstHash == null) {
                    firstHash = currentHash;
                }

                ObjectNode lineNode = AuditHashChain.canonicalMapper().createObjectNode();
                lineNode.put("prevHash", prevHash);
                lineNode.put("hash", currentHash);
                lineNode.set("record", recordNode);

                ndjson.append(AuditHashChain.canonicalMapper().writeValueAsString(lineNode)).append('\n');
                prevHash = currentHash;
            }
        }

        byte[] fileBytes = ndjson.toString().getBytes(StandardCharsets.UTF_8);
        String fileSha256 = AuditHashChain.sha256Hex(fileBytes);
        String objectKey = AuditHashChain.objectKey(topic, partition, startOffset, endOffset);

        // Crash-safe upload to MinIO WORM (outside DB TX)
        if (!wormStorage.existsWithMatchingSha256(objectKey, fileSha256)) {
            Map<String, String> metadata = Map.of(
                    MinioAuditWormStorage.META_FIRST_HASH, firstHash,
                    MinioAuditWormStorage.META_LAST_HASH, prevHash,
                    MinioAuditWormStorage.META_RECORD_COUNT, String.valueOf(pending.size()),
                    MinioAuditWormStorage.META_FILE_SHA256, fileSha256
            );
            wormStorage.putBatchObject(objectKey, fileBytes, metadata);
        }

        // Step 3 (Short TX-Commit): Persist checkpoint + manifest
        txService.commitBatchCheckpoint(
                topic,
                partition,
                startOffset,
                endOffset,
                objectKey,
                firstPrevHash,
                prevHash,
                fileSha256,
                pending.size()
        );

        Counter.builder("finflow.audit.batches.written.total")
                .description("Total audit WORM batch files written to MinIO")
                .tag("partition", String.valueOf(partition))
                .register(meterRegistry)
                .increment();
        Counter.builder("finflow.audit.records.written.total")
                .description("Total audit records written into hash-chained WORM files")
                .register(meterRegistry)
                .increment(pending.size());

        log.info(
                "Committed audit WORM batch topic={} partition={} offsets={}..{} records={} objectKey={} headHash={}",
                topic,
                partition,
                startOffset,
                endOffset,
                pending.size(),
                objectKey,
                prevHash
        );
    }

    private ObjectNode buildCanonicalRecordNode(ConsumerRecord<String, String> record) {
        JsonNode rawPayload = parsePayloadJson(record.value());
        JsonNode sanitizedPayload = sanitizePiiNode(rawPayload);
        JsonNode canonicalPayload = AuditHashChain.canonicalizeNode(sanitizedPayload);

        String eventId = firstNonBlank(
                KafkaTraceContext.headerAsString(record, "eventId"),
                textField(canonicalPayload, "eventId"),
                "OFFSET-" + record.partition() + "-" + record.offset()
        );
        String eventType = firstNonBlank(
                KafkaTraceContext.headerAsString(record, "eventType"),
                textField(canonicalPayload, "eventType"),
                "AUDIT_EVENT"
        );
        String occurredAt = firstNonBlank(
                textField(canonicalPayload, "occurredAt"),
                Instant.ofEpochMilli(record.timestamp() > 0 ? record.timestamp() : System.currentTimeMillis()).toString()
        );
        String traceId = firstNonBlank(
                MDC.get(TraceContextFilter.MDC_TRACE_ID),
                textField(canonicalPayload, "traceId")
        );

        ObjectNode recordNode = AuditHashChain.canonicalMapper().createObjectNode();
        recordNode.put("eventId", eventId);
        recordNode.put("eventType", eventType);
        recordNode.put("kafkaOffset", record.offset());
        recordNode.put("kafkaPartition", record.partition());
        recordNode.put("kafkaTopic", record.topic());
        recordNode.put("occurredAt", occurredAt);
        recordNode.set("payload", canonicalPayload);
        if (traceId != null) {
            recordNode.put("traceId", traceId);
        } else {
            recordNode.putNull("traceId");
        }
        return recordNode;
    }

    /**
     * Defense-in-depth PII sanitizer: masks any raw account number fields before persisting to immutable MinIO WORM.
     */
    static JsonNode sanitizePiiNode(JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        if (node.isObject()) {
            ObjectNode sanitized = AuditHashChain.canonicalMapper().createObjectNode();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                String key = entry.getKey();
                JsonNode val = entry.getValue();
                if (isAccountFieldName(key) && val != null && !val.isNull() && val.isValueNode()) {
                    sanitized.put(key, maskAccountValue(val.asString()));
                } else {
                    sanitized.set(key, sanitizePiiNode(val));
                }
            }
            return sanitized;
        }
        if (node.isArray()) {
            ArrayNode arr = AuditHashChain.canonicalMapper().createArrayNode();
            for (JsonNode item : node) {
                arr.add(sanitizePiiNode(item));
            }
            return arr;
        }
        return node;
    }

    private static boolean isAccountFieldName(String fieldName) {
        if (fieldName == null) {
            return false;
        }
        String lower = fieldName.toLowerCase(Locale.ROOT);
        return lower.equals("fromaccount")
                || lower.equals("toaccount")
                || lower.equals("from_account")
                || lower.equals("to_account")
                || lower.equals("accountno")
                || lower.equals("account_no")
                || lower.equals("accountnumber")
                || lower.equals("account_number")
                || lower.equals("fromaccountmasked")
                || lower.equals("toaccountmasked")
                || lower.endsWith("accountno")
                || lower.endsWith("accountnumber");
    }

    private static String maskAccountValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return "****";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("****")) {
            return trimmed;
        }
        if (trimmed.length() <= 4) {
            return "****";
        }
        return "****" + trimmed.substring(trimmed.length() - 4);
    }

    private JsonNode parsePayloadJson(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return AuditHashChain.canonicalMapper().createObjectNode();
        }
        try {
            return AuditHashChain.canonicalMapper().readTree(rawValue);
        } catch (Exception ex) {
            ObjectNode fallback = AuditHashChain.canonicalMapper().createObjectNode();
            fallback.put("raw", rawValue);
            return fallback;
        }
    }

    private String textField(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String text = node.get(field).asString();
        return text != null && !text.isBlank() ? text : null;
    }

    private String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    private record TopicPartitionKey(String topic, int partition) {
    }
}
