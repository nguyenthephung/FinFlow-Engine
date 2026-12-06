package io.finflow.audit.application;

import io.finflow.audit.domain.AuditBatchCheckpoint;
import io.finflow.audit.domain.AuditHashChain;
import io.finflow.audit.infrastructure.AuditWormStorage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuditWriterAndVerifierTest {

    private InMemoryWormStorage storage;
    private AuditCheckpointTxService txService;
    private AuditBatchWriterService writerService;
    private AuditVerificationService verificationService;

    private final AtomicLong currentLastOffset = new AtomicLong(-1L);
    private final AtomicReference<String> currentLastHash = new AtomicReference<>(AuditHashChain.GENESIS_HASH);
    private final AtomicReference<String> currentLastObjectKey = new AtomicReference<>(null);

    @BeforeEach
    void setUp() {
        storage = new InMemoryWormStorage();
        txService = mock(AuditCheckpointTxService.class);
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

        when(txService.readCheckpoint("audit.events", 0)).thenAnswer(inv -> {
            AuditBatchCheckpoint cp = mock(AuditBatchCheckpoint.class);
            when(cp.getTopic()).thenReturn("audit.events");
            when(cp.getPartitionId()).thenReturn(0);
            when(cp.getLastOffset()).thenReturn(currentLastOffset.get());
            when(cp.getLastHash()).thenReturn(currentLastHash.get());
            when(cp.getLastObjectKey()).thenReturn(currentLastObjectKey.get());
            return cp;
        });

        doAnswer(inv -> {
            currentLastOffset.set(inv.getArgument(3));
            currentLastObjectKey.set(inv.getArgument(4));
            currentLastHash.set(inv.getArgument(6));
            return null;
        }).when(txService).commitBatchCheckpoint(
                eq("audit.events"), eq(0), anyLong(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyInt()
        );

        when(txService.listManifests("audit.events", null)).thenReturn(List.of());
        when(txService.listCheckpoints("audit.events")).thenAnswer(inv -> {
            if (currentLastOffset.get() < 0) {
                return List.of();
            }
            AuditBatchCheckpoint cp = mock(AuditBatchCheckpoint.class);
            when(cp.getTopic()).thenReturn("audit.events");
            when(cp.getPartitionId()).thenReturn(0);
            when(cp.getLastOffset()).thenReturn(currentLastOffset.get());
            when(cp.getLastHash()).thenReturn(currentLastHash.get());
            when(cp.getLastObjectKey()).thenReturn(currentLastObjectKey.get());
            return List.of(cp);
        });

        writerService = new AuditBatchWriterService(txService, storage, meterRegistry);
        verificationService = new AuditVerificationService(storage, txService, meterRegistry);
    }

    @Test
    void writeTwoBatchesAndDeduplicate_verifyReturnsValid() {
        writerService.processBatch(List.of(
                record(0, "E0", "1500000.00"),
                record(1, "E1", "2500000.00")
        ));
        // Redeliver offset 1 alongside new offset 2 -> offset 1 must be deduplicated
        writerService.processBatch(List.of(
                record(1, "E1", "2500000.00"),
                record(2, "E2", "3500000.00")
        ));

        assertThat(storage.objects).hasSize(2);
        assertThat(storage.objects.keySet()).containsExactly(
                "audit/audit.events/0/00000000000000000000-00000000000000000001.jsonl",
                "audit/audit.events/0/00000000000000000002-00000000000000000002.jsonl"
        );

        var report = verificationService.verify("audit.events", null);

        assertThat(report.status()).isEqualTo("VALID");
        assertThat(report.totalFilesVerified()).isEqualTo(2);
        assertThat(report.totalRecordsVerified()).isEqualTo(3L);
        assertThat(report.partitions()).hasSize(1);
        assertThat(report.partitions().getFirst().headHash()).isEqualTo(currentLastHash.get());
    }

    @Test
    void singleByteTamperedInMinioObject_verifierDetectsHashMismatchImmediately() {
        writerService.processBatch(List.of(
                record(0, "E0", "1500000.00"),
                record(1, "E1", "2500000.00")
        ));

        String key = "audit/audit.events/0/00000000000000000000-00000000000000000001.jsonl";
        String original = new String(storage.objects.get(key), StandardCharsets.UTF_8);
        String tampered = original.replace("1500000.00", "1500000.01");
        assertThat(tampered).isNotEqualTo(original);
        storage.objects.put(key, tampered.getBytes(StandardCharsets.UTF_8));

        var report = verificationService.verify("audit.events", null);

        assertThat(report.status()).isEqualTo("TAMPERED");
        assertThat(report.partitions().getFirst().errors())
                .anySatisfy(err -> {
                    assertThat(err.errorType()).isEqualTo("HASH_MISMATCH");
                    assertThat(err.objectKey()).isEqualTo(key);
                    assertThat(err.lineNumber()).isEqualTo(1);
                    assertThat(err.offset()).isEqualTo(0L);
                });
    }

    @Test
    void deletedFirstBatchFile_verifierDetectsBrokenChainLinkage() {
        writerService.processBatch(List.of(record(0, "E0", "1500000.00")));
        writerService.processBatch(List.of(record(1, "E1", "2500000.00")));

        storage.objects.remove("audit/audit.events/0/00000000000000000000-00000000000000000000.jsonl");

        var report = verificationService.verify("audit.events", null);

        assertThat(report.status()).isEqualTo("TAMPERED");
        assertThat(report.partitions().getFirst().errors())
                .anySatisfy(err -> assertThat(err.errorType()).isEqualTo("PREV_HASH_MISMATCH"));
    }

    @Test
    void rawAccountFieldsInPayload_maskedBeforeWritingToWormAndVerifiesValid() {
        String rawPayload = """
                {"eventId":"E9","eventType":"TRANSFER_AUDIT_RECORD","fromAccount":"1000000001","toAccount":"1000000002","amount":500000.00,"occurredAt":"2026-12-06T06:00:00Z"}
                """.trim();
        ConsumerRecord<String, String> rec = new ConsumerRecord<>("audit.events", 0, 0L, "TXN-1", rawPayload);

        writerService.processBatch(List.of(rec));

        String key = "audit/audit.events/0/00000000000000000000-00000000000000000000.jsonl";
        String written = new String(storage.objects.get(key), StandardCharsets.UTF_8);
        assertThat(written)
                .doesNotContain("1000000001")
                .doesNotContain("1000000002")
                .contains("****0001")
                .contains("****0002");

        var report = verificationService.verify("audit.events", null);
        assertThat(report.status()).isEqualTo("VALID");
        assertThat(report.totalRecordsVerified()).isEqualTo(1L);
    }

    private ConsumerRecord<String, String> record(long offset, String eventId, String amount) {
        String payload = """
                {"eventId":"%s","eventType":"TRANSFER_AUDIT_RECORD","aggregateId":"01JEX5K9Q1A2B3C4D5E6F7G8H9","amount":%s,"currency":"VND","occurredAt":"2026-12-06T06:00:00Z","traceId":"4bf92f3577b34da6a3ce929d0e0e4736"}
                """.formatted(eventId, amount).trim();
        return new ConsumerRecord<>("audit.events", 0, offset, "01JEX5K9Q1A2B3C4D5E6F7G8H9", payload);
    }

    static class InMemoryWormStorage implements AuditWormStorage {
        final Map<String, byte[]> objects = new TreeMap<>();

        @Override
        public boolean existsWithMatchingSha256(String objectKey, String expectedFileSha256) {
            byte[] existing = objects.get(objectKey);
            return existing != null && expectedFileSha256.equalsIgnoreCase(AuditHashChain.sha256Hex(existing));
        }

        @Override
        public void putBatchObject(String objectKey, byte[] content, Map<String, String> userMetadata) {
            objects.put(objectKey, content);
        }

        @Override
        public List<String> listObjectKeys(String prefix) {
            return objects.keySet().stream().filter(k -> k.startsWith(prefix)).toList();
        }

        @Override
        public byte[] getObjectBytes(String objectKey) {
            return objects.get(objectKey);
        }
    }
}
