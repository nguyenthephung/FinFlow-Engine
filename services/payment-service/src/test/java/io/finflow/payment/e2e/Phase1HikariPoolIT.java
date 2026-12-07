package io.finflow.payment.e2e;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Acceptance Test #9 (docs/specs/phase-1-spec.md Section 11.3):
 * Proves payment-service releases DB connections between TX1 and TX2 by running
 * 5 parallel transfers against HIGH_LATENCY (2000ms) with HikariCP pool size = 2
 * and connection-timeout = 1500ms (< 2000ms).
 * If DB connections were held during the Core HTTP call, threads 3-5 would fail
 * with "HikariPool - Connection is not available".
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.hikari.maximum-pool-size=2",
                "spring.datasource.hikari.connection-timeout=1500"
        }
)
class Phase1HikariPoolIT {

    private static final Phase1E2EEnvironment ENV = Phase1E2EEnvironment.getInstance();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    @LocalServerPort
    int paymentPort;

    @Autowired
    DataSource dataSource;

    @Autowired
    ObjectMapper objectMapper;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        ENV.registerPaymentProperties(registry);
        registry.add("finflow.reconciler.enabled", () -> "false");
        registry.add("finflow.outbox.enabled", () -> "false");
    }

    @BeforeEach
    void setUp() throws Exception {
        ENV.setChaosConfig("NORMAL", 0);
        ENV.resetCoreAccountsToSeed();
    }

    @AfterEach
    void tearDown() throws Exception {
        ENV.setChaosConfig("NORMAL", 0);
    }

    @Test
    void transfer_duringHighLatency_dbConnectionReleased() throws Exception {
        assertThat(dataSource).isInstanceOf(HikariDataSource.class);
        HikariDataSource hikari = (HikariDataSource) dataSource;
        assertThat(hikari.getMaximumPoolSize()).isEqualTo(2);
        assertThat(hikari.getConnectionTimeout()).isEqualTo(1500L);

        // Configure mock-core-esb to sleep 2000ms (> HikariCP connection-timeout 1500ms, < RestClient readTimeout 3000ms)
        ENV.setChaosConfig("HIGH_LATENCY", 2000);

        // 5 distinct source accounts so Redisson locks do not serialize them — all 5 hit Core concurrently
        List<String[]> pairs = List.of(
                new String[]{"1000000001", "1000000002"},
                new String[]{"1000000002", "1000000003"},
                new String[]{"1000000003", "1000000004"},
                new String[]{"1000000004", "1000000005"},
                new String[]{"1000000005", "1000000001"}
        );
        BigDecimal totalBefore = ENV.getTotalCoreBalance();
        int requests = pairs.size();
        CountDownLatch ready = new CountDownLatch(requests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();

        long startNanos = System.nanoTime();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < requests; i++) {
                String from = pairs.get(i)[0];
                String to = pairs.get(i)[1];
                String idemKey = UUID.randomUUID().toString();
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    String payload = """
                            {
                              "fromAccount": "%s",
                              "toAccount": "%s",
                              "amount": 100000.00,
                              "currency": "VND",
                              "description": "High latency pool=2 test"
                            }
                            """.formatted(from, to);
                    HttpRequest req = HttpRequest.newBuilder()
                            .uri(URI.create("http://127.0.0.1:" + paymentPort + "/api/v1/transfers"))
                            .header("Content-Type", "application/json")
                            .header("Idempotency-Key", idemKey)
                            .header("X-User-Id", "user-pool-" + from)
                            .timeout(Duration.ofSeconds(15))
                            .POST(HttpRequest.BodyPublishers.ofString(payload))
                            .build();
                    return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<HttpResponse<String>> f : futures) {
                HttpResponse<String> resp = f.get(15, TimeUnit.SECONDS);
                assertThat(resp.statusCode())
                        .as("Expected 200 OK without HikariPool exhaustion; body=%s", resp.body())
                        .isEqualTo(200);
                JsonNode json = objectMapper.readTree(resp.body());
                assertThat(json.get("status").asString()).isEqualTo("SUCCESS");
                assertThat(json.get("coreTxnId").asString()).startsWith("CORE-");
            }
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        // All 5 ran concurrently in ~2s (not sequentially in 5x2s = 10s), sharing only 2 DB connections
        assertThat(elapsedMs).isGreaterThanOrEqualTo(2000L).isLessThan(5000L);
        assertThat(ENV.getTotalCoreBalance()).isEqualByComparingTo(totalBefore);
        assertThat(ENV.countDuplicateCoreLedgerEntries()).isZero();
    }
}
