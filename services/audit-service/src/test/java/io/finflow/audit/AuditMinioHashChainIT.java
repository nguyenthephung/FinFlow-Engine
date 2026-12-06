package io.finflow.audit;

import com.github.f4b6a3.ulid.UlidCreator;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3 Integration Test for audit-service (Real Testcontainers: PostgreSQL 16 + Apache Kafka 3.8.0 + MinIO):
 * 1. Produce 5 audit events -> audit-service writes SHA-256 hash-chained JSONL to real MinIO.
 * 2. POST /api/v1/audit/verify returns VALID (totalRecordsVerified = 5).
 * 3. Tamper 1 single character in the JSONL object on MinIO.
 * 4. POST /api/v1/audit/verify detects TAMPERED (VALID = false) and pinpoints the exact tampered record.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuditMinioHashChainIT {

    private static final String MINIO_USER = "finflow";
    private static final String MINIO_PASS = "finflow_minio_pw";
    private static final String BUCKET = "finflow-audit-worm";

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("audit_db")
            .withUsername("audit_svc")
            .withPassword("audit_pw");

    private static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    private static final GenericContainer<?> MINIO = new GenericContainer<>(
            DockerImageName.parse("pgsty/minio:RELEASE.2026-08-04T00-00-00Z")
    )
            .withEnv("MINIO_ROOT_USER", MINIO_USER)
            .withEnv("MINIO_ROOT_PASSWORD", MINIO_PASS)
            .withCommand("server", "/data")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000).withStartupTimeout(Duration.ofSeconds(30)));

    private static S3Client testS3Client;

    static {
        POSTGRES.start();
        KAFKA.start();
        MINIO.start();

        String minioEndpoint = "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000);
        testS3Client = S3Client.builder()
                .endpointOverride(URI.create(minioEndpoint))
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(MINIO_USER, MINIO_PASS)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
        testS3Client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
    }

    @LocalServerPort
    private int port;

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
        registry.add("finflow.audit.minio.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        registry.add("finflow.audit.minio.access-key", () -> MINIO_USER);
        registry.add("finflow.audit.minio.secret-key", () -> MINIO_PASS);
        registry.add("finflow.audit.minio.bucket", () -> BUCKET);
    }

    @BeforeAll
    static void createAuditTopic() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()
        ))) {
            admin.createTopics(List.of(new NewTopic("audit.events", 1, (short) 1)))
                    .all()
                    .get(15, TimeUnit.SECONDS);
        }
    }

    @Test
    void auditHashChain_fiveEventsWrittenToMinio_verifiesValidThenDetectsSingleByteTamper() throws Exception {
        // 1. Produce 5 audit events to real Kafka topic audit.events
        Properties producerProps = new Properties();
        producerProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());

        List<String> eventIds = new ArrayList<>();
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(producerProps)) {
            for (int i = 1; i <= 5; i++) {
                String eventId = UlidCreator.getMonotonicUlid().toString();
                String transferId = UlidCreator.getMonotonicUlid().toString();
                eventIds.add(eventId);

                String payload = """
                        {
                          "eventId": "%s",
                          "eventType": "TRANSFER_AUDIT_RECORD",
                          "occurredAt": "%s",
                          "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
                          "actorId": "user-audit-01",
                          "aggregateType": "TRANSFER",
                          "aggregateId": "%s",
                          "fromAccountMasked": "****0001",
                          "toAccountMasked": "****0002",
                          "amount": 100000%d.00,
                          "currency": "VND",
                          "status": "SUCCESS"
                        }
                        """.formatted(eventId, Instant.now().toString(), transferId, i);

                ProducerRecord<String, String> rec = new ProducerRecord<>("audit.events", 0, transferId, payload);
                rec.headers().add(new RecordHeader("eventId", eventId.getBytes(StandardCharsets.UTF_8)));
                rec.headers().add(new RecordHeader("eventType", "TRANSFER_AUDIT_RECORD".getBytes(StandardCharsets.UTF_8)));
                rec.headers().add(new RecordHeader("X-Trace-Id", "4bf92f3577b34da6a3ce929d0e0e4736".getBytes(StandardCharsets.UTF_8)));
                producer.send(rec).get(10, TimeUnit.SECONDS);
            }
        }

        // 2. Wait until audit-service checkpoints all 5 records to Postgres & MinIO
        awaitCondition(Duration.ofSeconds(25), () -> {
            Long total = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(total_records), 0) FROM audit_batch_checkpoint WHERE topic = 'audit.events'",
                    Long.class
            );
            return total != null && total == 5L;
        });

        // 3. Call POST /api/v1/audit/verify -> must return VALID with 5 records verified
        HttpRequest verifyReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/v1/audit/verify"))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> validResp = httpClient.send(verifyReq, HttpResponse.BodyHandlers.ofString());
        assertThat(validResp.statusCode()).isEqualTo(200);
        JsonNode validJson = objectMapper.readTree(validResp.body());
        assertThat(validJson.get("status").asString()).isEqualTo("VALID");
        assertThat(validJson.get("totalRecordsVerified").asLong()).isEqualTo(5L);
        assertThat(validJson.path("partitions").get(0).path("errors")).isEmpty();

        // 4. Find the MinIO JSONL object containing the 3rd event (amount 1000003.00) and tamper 1 single character
        List<S3Object> objects = testS3Client.listObjectsV2(ListObjectsV2Request.builder()
                .bucket(BUCKET)
                .prefix("audit/audit.events/0/")
                .build()).contents();
        assertThat(objects).isNotEmpty();

        String targetObjectKey = null;
        String originalContent = null;
        int expectedTamperedLineNumber = -1;
        for (S3Object obj : objects) {
            byte[] bytes = testS3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(BUCKET)
                    .key(obj.key())
                    .build()).asByteArray();
            String content = new String(bytes, StandardCharsets.UTF_8);
            if (content.contains(eventIds.get(2))) {
                targetObjectKey = obj.key();
                originalContent = content;
                String[] lines = content.split("\n");
                for (int idx = 0; idx < lines.length; idx++) {
                    if (lines[idx].contains(eventIds.get(2))) {
                        expectedTamperedLineNumber = idx + 1;
                        break;
                    }
                }
                break;
            }
        }
        assertThat(targetObjectKey).isNotNull();
        assertThat(originalContent).contains("1000003.00");
        assertThat(expectedTamperedLineNumber).isGreaterThan(0);

        // Tamper 1 single digit: 1000003.00 -> 1000009.00
        String tamperedContent = originalContent.replace("1000003.00", "1000009.00");
        assertThat(tamperedContent).isNotEqualTo(originalContent);

        testS3Client.putObject(
                PutObjectRequest.builder()
                        .bucket(BUCKET)
                        .key(targetObjectKey)
                        .contentType("application/x-ndjson")
                        .build(),
                RequestBody.fromBytes(tamperedContent.getBytes(StandardCharsets.UTF_8))
        );

        // 5. Call POST /api/v1/audit/verify again -> MUST detect TAMPERED and pinpoint the exact tampered record
        HttpResponse<String> tamperedResp = httpClient.send(verifyReq, HttpResponse.BodyHandlers.ofString());
        assertThat(tamperedResp.statusCode()).isEqualTo(200);
        JsonNode tamperedJson = objectMapper.readTree(tamperedResp.body());
        assertThat(tamperedJson.get("status").asString()).isEqualTo("TAMPERED");

        JsonNode errors = tamperedJson.path("partitions").get(0).path("errors");
        assertThat(errors).isNotEmpty();

        boolean foundExactHashMismatch = false;
        for (JsonNode err : errors) {
            if ("HASH_MISMATCH".equals(err.path("errorType").asString())
                    && targetObjectKey.equals(err.path("objectKey").asString())
                    && err.path("lineNumber").asInt() == expectedTamperedLineNumber
                    && err.path("offset").asLong() == 2L) {
                foundExactHashMismatch = true;
                break;
            }
        }
        assertThat(foundExactHashMismatch)
                .as("Expected HASH_MISMATCH at objectKey=%s lineNumber=%d offset=2, got errors=%s",
                        targetObjectKey, expectedTamperedLineNumber, errors)
                .isTrue();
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
