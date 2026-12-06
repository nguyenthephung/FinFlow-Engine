package io.finflow.notification;

import com.github.f4b6a3.ulid.UlidCreator;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3 Integration Tests for notification-service (Real Testcontainers: PostgreSQL 16 + Apache Kafka 3.8.0):
 * 1. Duplicate event published twice -> user_inbox has exactly 1 record, notification_log deduped per (event_id, channel).
 * 2. Permanent SMS/Email failure -> routed to transfer.events-sms-dlt while noti-ws-inbox still succeeds normally.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationKafkaIT {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("notification_db")
            .withUsername("notification_svc")
            .withPassword("notification_pw");

    private static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("finflow.notification.retry.attempts", () -> "3");
        registry.add("finflow.notification.retry.delay-ms", () -> "100");
        registry.add("finflow.notification.retry.multiplier", () -> "1.5");
        registry.add("finflow.notification.retry.max-delay-ms", () -> "300");
        registry.add("finflow.notification.fail-sms-for-users[0]", () -> "user-fail-sms");
    }

    @BeforeAll
    static void createMainTopic() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()
        ))) {
            admin.createTopics(List.of(new NewTopic("transfer.events", 1, (short) 1)))
                    .all()
                    .get(15, TimeUnit.SECONDS);
        }
    }

    @BeforeEach
    void cleanDb() {
        jdbcTemplate.update("DELETE FROM user_inbox");
        jdbcTemplate.update("DELETE FROM notification_log");
    }

    @Test
    void duplicateTransferEvent_deliveredTwice_createsExactlyOneInboxRecordAndDedupesLogs() throws Exception {
        String eventId = UlidCreator.getMonotonicUlid().toString();
        String transferId = UlidCreator.getMonotonicUlid().toString();
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String payload = buildTransferCompletedPayload(eventId, transferId, "user-idem-01", traceId);

        // Publish the exact same event TWICE into transfer.events
        sendTransferEvent(transferId, eventId, traceId, payload);
        sendTransferEvent(transferId, eventId, traceId, payload);

        // Wait until all 3 channels (INBOX_WS, SMS, EMAIL) are marked SENT
        awaitCondition(Duration.ofSeconds(20), () -> {
            Integer sentCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notification_log WHERE event_id = ? AND status = 'SENT'",
                    Integer.class,
                    eventId
            );
            return sentCount != null && sentCount == 3;
        });

        // Allow brief settling window to ensure the duplicate delivery has also been consumed and skipped
        Thread.sleep(1000);

        Integer inboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_inbox WHERE event_id = ?",
                Integer.class,
                eventId
        );
        assertThat(inboxCount).isEqualTo(1);

        List<Map<String, Object>> logs = jdbcTemplate.queryForList(
                "SELECT channel, status, attempts FROM notification_log WHERE event_id = ? ORDER BY channel",
                eventId
        );
        assertThat(logs).hasSize(3);
        assertThat(logs).allSatisfy(row -> {
            assertThat(row.get("status")).isEqualTo("SENT");
            assertThat(row.get("attempts")).isEqualTo(1);
        });

        // Verify GET /api/v1/inbox returns the single masked item
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/v1/inbox"))
                .header("X-User-Id", "user-idem-01")
                .GET()
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        JsonNode inboxPage = objectMapper.readTree(resp.body());
        assertThat(inboxPage.get("totalElements").asLong()).isEqualTo(1L);
        assertThat(inboxPage.path("items").get(0).get("body").asString())
                .contains("****0001")
                .contains("****0002")
                .doesNotContain("1000000001");
    }

    @Test
    void smsChannelPermanentFailure_routesToDltWhileWsInboxStillSucceeds() throws Exception {
        String eventId = UlidCreator.getMonotonicUlid().toString();
        String transferId = UlidCreator.getMonotonicUlid().toString();
        String traceId = "abcdef1234567890abcdef1234567890";
        String payload = buildTransferCompletedPayload(eventId, transferId, "user-fail-sms", traceId);

        sendTransferEvent(transferId, eventId, traceId, payload);

        // 1. noti-ws-inbox MUST still succeed independently
        awaitCondition(Duration.ofSeconds(20), () -> {
            Integer wsSent = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notification_log WHERE event_id = ? AND channel = 'INBOX_WS' AND status = 'SENT'",
                    Integer.class,
                    eventId
            );
            return wsSent != null && wsSent == 1;
        });

        Integer inboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_inbox WHERE event_id = ? AND user_id = 'user-fail-sms'",
                Integer.class,
                eventId
        );
        assertThat(inboxCount).isEqualTo(1);

        // 2. noti-sms-email MUST exhaust retries and route to transfer.events-sms-dlt
        awaitCondition(Duration.ofSeconds(25), () -> {
            Integer dltCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notification_log WHERE event_id = ? AND channel IN ('SMS', 'EMAIL') AND status = 'DLT'",
                    Integer.class,
                    eventId
            );
            return dltCount != null && dltCount == 2;
        });

        List<Map<String, Object>> smsEmailLogs = jdbcTemplate.queryForList(
                "SELECT channel, status, attempts FROM notification_log WHERE event_id = ? AND channel IN ('SMS', 'EMAIL') ORDER BY channel",
                eventId
        );
        assertThat(smsEmailLogs).hasSize(2);
        assertThat(smsEmailLogs).allSatisfy(row -> {
            assertThat(row.get("status")).isEqualTo("DLT");
            assertThat((Integer) row.get("attempts")).isGreaterThanOrEqualTo(3);
        });

        // 3. Verify the message actually landed in Kafka DLT topic transfer.events-sms-dlt
        boolean foundInDlt = pollTopicForEventId("transfer.events-sms-dlt", eventId, Duration.ofSeconds(15));
        assertThat(foundInDlt).isTrue();
    }

    private void sendTransferEvent(String transferId, String eventId, String traceId, String payload) throws Exception {
        ProducerRecord<String, String> record = new ProducerRecord<>("transfer.events", transferId, payload);
        record.headers().add(new RecordHeader("eventId", eventId.getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("eventType", "TRANSFER_COMPLETED".getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("X-Trace-Id", traceId.getBytes(StandardCharsets.UTF_8)));
        kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);
    }

    private String buildTransferCompletedPayload(String eventId, String transferId, String userId, String traceId) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "TRANSFER_COMPLETED",
                  "occurredAt": "%s",
                  "traceId": "%s",
                  "transferId": "%s",
                  "userId": "%s",
                  "fromAccountMasked": "****0001",
                  "toAccountMasked": "****0002",
                  "amount": 1500000.00,
                  "fee": 0.00,
                  "currency": "VND",
                  "status": "SUCCESS",
                  "coreTxnId": "CORE-TEST-001",
                  "failCode": null
                }
                """.formatted(eventId, Instant.now().toString(), traceId, transferId, userId);
    }

    private boolean pollTopicForEventId(String topic, String expectedEventId, Duration timeout) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-verifier-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        long deadline = System.nanoTime() + timeout.toNanos();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            while (System.nanoTime() < deadline) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(250));
                for (ConsumerRecord<String, String> rec : records) {
                    if (rec.value() != null && rec.value().contains(expectedEventId)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void awaitCondition(Duration timeout, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(150);
        }
        assertThat(condition.getAsBoolean()).as("Condition not met within " + timeout).isTrue();
    }
}
