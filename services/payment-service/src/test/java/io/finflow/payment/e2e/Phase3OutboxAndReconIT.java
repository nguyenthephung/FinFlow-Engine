package io.finflow.payment.e2e;

import com.github.f4b6a3.ulid.UlidCreator;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3 Integration Tests (Real Testcontainers: PostgreSQL 16 + Redis 7 + Apache Kafka 3.8.0 + mock-core-esb):
 * 1. Outbox -> Kafka E2E (transfer creation -> Outbox Relay -> SENT + Kafka messages with traceId)
 * 2. EOD Reconciliation T+0 (matched + MISSING_IN_PAYMENT + AMOUNT_MISMATCH + idempotent re-run)
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Phase3OutboxAndReconIT {

    private static final Phase1E2EEnvironment ENV = Phase1E2EEnvironment.getInstance();
    private static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    static {
        KAFKA.start();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate paymentJdbc;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        ENV.registerPaymentProperties(registry);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        // Disable background schedulers so tests drive relayOnce and EOD deterministically
        registry.add("finflow.outbox.enabled", () -> "false");
        registry.add("finflow.reconciler.enabled", () -> "false");
        registry.add("finflow.eod-recon.enabled", () -> "false");
    }

    @BeforeAll
    static void createKafkaTopics() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()
        ))) {
            admin.createTopics(List.of(
                    new NewTopic("transfer.events", 1, (short) 1),
                    new NewTopic("audit.events", 1, (short) 1)
            )).all().get(15, TimeUnit.SECONDS);
        }
    }

    @BeforeEach
    void resetState() throws Exception {
        ENV.setChaosConfig("NORMAL", 0);
        ENV.resetCoreAccountsToSeed();
        ENV.coreJdbc().update("DELETE FROM core_ledger_entry");
        paymentJdbc.update("DELETE FROM recon_exception");
        paymentJdbc.update("DELETE FROM outbox_event");
        paymentJdbc.update("DELETE FROM transfer_approval");
        paymentJdbc.update("DELETE FROM transfer");
        paymentJdbc.update("DELETE FROM idempotency_key");
    }

    @Test
    void outboxRelay_transferCreated_publishesToKafkaWithTraceIdAndMarksSent() throws Exception {
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String traceparent = "00-" + traceId + "-00f067aa0ba902b7-01";
        String idemKey = UUID.randomUUID().toString();

        String transferBody = """
                {
                  "fromAccount": "1000000001",
                  "toAccount": "1000000002",
                  "amount": 1500000.00,
                  "currency": "VND",
                  "description": "Phase 3 Outbox E2E"
                }
                """;

        HttpRequest transferReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/v1/transfers"))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", idemKey)
                .header("X-User-Id", "user-outbox-e2e")
                .header("traceparent", traceparent)
                .POST(HttpRequest.BodyPublishers.ofString(transferBody))
                .build();

        HttpResponse<String> transferResp = httpClient.send(transferReq, HttpResponse.BodyHandlers.ofString());
        assertThat(transferResp.statusCode()).isEqualTo(200);
        JsonNode transferJson = objectMapper.readTree(transferResp.body());
        String transferId = transferJson.get("transferId").asString();
        assertThat(transferJson.get("status").asString()).isEqualTo("SUCCESS");

        Integer newCountBefore = paymentJdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = ? AND status = 'NEW'",
                Integer.class,
                transferId
        );
        assertThat(newCountBefore).isGreaterThanOrEqualTo(3);

        // Trigger Outbox Relay via REST API
        HttpRequest relayReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/v1/outbox/relay-once"))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> relayResp = httpClient.send(relayReq, HttpResponse.BodyHandlers.ofString());
        assertThat(relayResp.statusCode()).isEqualTo(200);
        JsonNode relaySummary = objectMapper.readTree(relayResp.body());
        assertThat(relaySummary.get("sent").asInt()).isEqualTo(newCountBefore);
        assertThat(relaySummary.get("failed").asInt()).isEqualTo(0);

        // Verify all outbox_event rows transitioned to SENT with sent_at populated and lease cleared
        Integer sentCountAfter = paymentJdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = ? AND status = 'SENT' AND sent_at IS NOT NULL AND locked_until IS NULL",
                Integer.class,
                transferId
        );
        assertThat(sentCountAfter).isEqualTo(newCountBefore);

        // Consume directly from real Kafka and verify messages + traceId headers
        List<ConsumerRecord<String, String>> consumed = pollKafkaRecords(
                List.of("transfer.events", "audit.events"),
                transferId,
                newCountBefore,
                Duration.ofSeconds(15)
        );
        assertThat(consumed).hasSize(newCountBefore);

        List<ConsumerRecord<String, String>> transferTopicRecords = consumed.stream()
                .filter(r -> "transfer.events".equals(r.topic()))
                .toList();
        List<ConsumerRecord<String, String>> auditTopicRecords = consumed.stream()
                .filter(r -> "audit.events".equals(r.topic()))
                .toList();

        assertThat(transferTopicRecords).isNotEmpty();
        assertThat(auditTopicRecords).isNotEmpty();

        for (ConsumerRecord<String, String> rec : consumed) {
            assertThat(rec.key()).isEqualTo(transferId);
            assertThat(headerValue(rec, "X-Trace-Id")).isEqualTo(traceId);
            assertThat(headerValue(rec, "traceparent")).startsWith("00-" + traceId + "-");
            assertThat(headerValue(rec, "aggregateId")).isEqualTo(transferId);
            assertThat(headerValue(rec, "eventId")).isNotBlank();
            assertThat(rec.value()).contains(transferId);
            assertThat(rec.value()).doesNotContain("1000000001");
            assertThat(rec.value()).doesNotContain("1000000002");
        }
    }

    @Test
    void eodReconciliation_matchedAndMismatchedTransactions_recordsExactReconExceptions() throws Exception {
        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);

        // 1. Matched transaction (SUCCESS in payment_db + POSTED in core_db, exact same amount)
        String matchedTransferId = createSuccessfulTransfer(new BigDecimal("1000000.00"), "Matched transfer");

        // 2. Amount mismatch transaction (payment_db = 2,000,000.00, core_db tampered to 2,500,000.00)
        String amountMismatchTransferId = createSuccessfulTransfer(new BigDecimal("2000000.00"), "Amount mismatch transfer");
        int coreUpdated = ENV.coreJdbc().update(
                "UPDATE core_ledger_entry SET amount = ? WHERE external_ref = ?",
                new BigDecimal("2500000.00"),
                amountMismatchTransferId
        );
        assertThat(coreUpdated).isEqualTo(1);

        // 3. Missing in payment_db (posted directly in mock-core-esb only)
        String coreOnlyRef = UlidCreator.getMonotonicUlid().toString();
        HttpResponse<String> directCoreResp = ENV.postCoreTransferDirect(
                coreOnlyRef,
                "1000000001",
                "1000000002",
                new BigDecimal("750000.00"),
                "Core-only ledger entry"
        );
        assertThat(directCoreResp.statusCode()).isEqualTo(200);

        // Run EOD Reconciliation job via REST API
        HttpRequest eodReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/v1/reconciliation/eod?date=" + todayUtc))
                .header("X-Operator-Id", "ops-eod-test")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> eodResp = httpClient.send(eodReq, HttpResponse.BodyHandlers.ofString());
        assertThat(eodResp.statusCode()).isEqualTo(200);

        JsonNode summary = objectMapper.readTree(eodResp.body());
        assertThat(summary.get("matchedCount").asInt()).isEqualTo(1);
        assertThat(summary.get("exceptionsDetected").asInt()).isEqualTo(2);
        assertThat(summary.get("newExceptionsRecorded").asInt()).isEqualTo(2);
        assertThat(summary.path("breakdown").get("MISSING_IN_PAYMENT").asInt()).isEqualTo(1);
        assertThat(summary.path("breakdown").get("AMOUNT_MISMATCH").asInt()).isEqualTo(1);
        assertThat(summary.path("breakdown").get("MISSING_IN_CORE").asInt()).isEqualTo(0);
        assertThat(summary.path("breakdown").get("STATUS_MISMATCH").asInt()).isEqualTo(0);

        // Verify recon_exception rows directly in payment_db
        List<Map<String, Object>> rows = paymentJdbc.queryForList(
                "SELECT transfer_id, type, status, our_amount, core_amount FROM recon_exception WHERE recon_date = ? ORDER BY type",
                todayUtc
        );
        assertThat(rows).hasSize(2);

        Map<String, Object> amountRow = rows.stream()
                .filter(r -> "AMOUNT_MISMATCH".equals(r.get("type")))
                .findFirst()
                .orElseThrow();
        assertThat(amountRow.get("transfer_id")).isEqualTo(amountMismatchTransferId);
        assertThat(amountRow.get("status")).isEqualTo("OPEN");
        assertThat((BigDecimal) amountRow.get("our_amount")).isEqualByComparingTo("2000000.00");
        assertThat((BigDecimal) amountRow.get("core_amount")).isEqualByComparingTo("2500000.00");

        Map<String, Object> missingInPaymentRow = rows.stream()
                .filter(r -> "MISSING_IN_PAYMENT".equals(r.get("type")))
                .findFirst()
                .orElseThrow();
        assertThat(missingInPaymentRow.get("transfer_id")).isEqualTo(coreOnlyRef);
        assertThat(missingInPaymentRow.get("status")).isEqualTo("OPEN");
        assertThat((BigDecimal) missingInPaymentRow.get("core_amount")).isEqualByComparingTo("750000.00");

        // Ensure matched transfer was NOT flagged
        Integer matchedExceptionCount = paymentJdbc.queryForObject(
                "SELECT COUNT(*) FROM recon_exception WHERE transfer_id = ?",
                Integer.class,
                matchedTransferId
        );
        assertThat(matchedExceptionCount).isEqualTo(0);

        // Re-running EOD for the same date must be idempotent (0 new records)
        HttpResponse<String> rerunResp = httpClient.send(eodReq, HttpResponse.BodyHandlers.ofString());
        assertThat(rerunResp.statusCode()).isEqualTo(200);
        JsonNode rerunSummary = objectMapper.readTree(rerunResp.body());
        assertThat(rerunSummary.get("newExceptionsRecorded").asInt()).isEqualTo(0);
        Integer totalExceptionRows = paymentJdbc.queryForObject(
                "SELECT COUNT(*) FROM recon_exception WHERE recon_date = ?",
                Integer.class,
                todayUtc
        );
        assertThat(totalExceptionRows).isEqualTo(2);
    }

    private String createSuccessfulTransfer(BigDecimal amount, String description) throws Exception {
        String body = """
                {
                  "fromAccount": "1000000001",
                  "toAccount": "1000000002",
                  "amount": %s,
                  "currency": "VND",
                  "description": "%s"
                }
                """.formatted(amount.toPlainString(), description);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/v1/transfers"))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .header("X-User-Id", "user-eod-test")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).get("transferId").asString();
    }

    private List<ConsumerRecord<String, String>> pollKafkaRecords(
            List<String> topics,
            String expectedKey,
            int expectedCount,
            Duration timeout
    ) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "phase3-outbox-verifier-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        List<ConsumerRecord<String, String>> matched = new ArrayList<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(topics);
            while (System.nanoTime() < deadline && matched.size() < expectedCount) {
                ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(250));
                for (ConsumerRecord<String, String> rec : polled) {
                    if (expectedKey.equals(rec.key())) {
                        matched.add(rec);
                    }
                }
            }
        }
        return matched;
    }

    private String headerValue(ConsumerRecord<String, String> record, String headerName) {
        Header header = record.headers().lastHeader(headerName);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
