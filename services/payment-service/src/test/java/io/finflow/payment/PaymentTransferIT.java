package io.finflow.payment;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PaymentTransferIT {

    private static HttpServer coreStubServer;
    private static final AtomicReference<StubBehavior> stubBehavior = new AtomicReference<>(StubBehavior.SUCCESS);
    private static final AtomicInteger coreCallCount = new AtomicInteger(0);

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    TransferRepository transferRepository;

    @Autowired
    OutboxEventRepository outboxEventRepository;

    @Autowired
    CircuitBreaker coreTransferCircuitBreaker;

    enum StubBehavior {
        SUCCESS,
        INSUFFICIENT_FUNDS,
        CORE_DOWN_503,
        TIMEOUT_800MS,
        SLOW_150MS_SUCCESS
    }

    @BeforeAll
    static void startCoreStub() throws IOException {
        coreStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        coreStubServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        coreStubServer.createContext("/core/transfers", PaymentTransferIT::handleCoreTransfer);
        coreStubServer.start();
    }

    @AfterAll
    static void stopCoreStub() {
        if (coreStubServer != null) {
            coreStubServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        registry.add("finflow.core.base-url", () -> "http://127.0.0.1:" + coreStubServer.getAddress().getPort());
        registry.add("finflow.core.connect-timeout-ms", () -> "1000");
        registry.add("finflow.core.read-timeout-ms", () -> "500");
        registry.add("finflow.maker-checker.enabled", () -> "false");
        registry.add("finflow.reconciler.enabled", () -> "false");
        registry.add("finflow.outbox.enabled", () -> "false");
    }

    @BeforeEach
    void resetStubAndBreaker() {
        stubBehavior.set(StubBehavior.SUCCESS);
        coreCallCount.set(0);
        coreTransferCircuitBreaker.reset();
    }

    @Test
    void transfer_validRequest_succeedsAndWritesOutboxAndXRay() throws Exception {
        String idemKey = UUID.randomUUID().toString();
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        MvcResult result = mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", idemKey)
                        .header("X-User-Id", "user-001")
                        .header("traceparent", traceparent)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fromAccount": "1000000001",
                                  "toAccount": "1000000002",
                                  "amount": 1500000.00,
                                  "currency": "VND",
                                  "description": "Happy path payment"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.coreTxnId").isNotEmpty())
                .andExpect(jsonPath("$.transferId").isNotEmpty())
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        String transferId = json.get("transferId").asString();

        // Verify outbox rows: TRANSFER_INITIATED, TRANSFER_COMPLETED, TRANSFER_AUDIT_RECORD
        List<OutboxEvent> events = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferId);
        assertThat(events).hasSize(3);
        assertThat(events).extracting(OutboxEvent::getEventType)
                .containsExactly("TRANSFER_INITIATED", "TRANSFER_COMPLETED", "TRANSFER_AUDIT_RECORD");
        assertThat(events).allSatisfy(ev -> {
            assertThat(ev.getTraceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
            assertThat(ev.getPayload()).contains("****0001").contains("****0002");
            assertThat(ev.getPayload()).doesNotContain("1000000001").doesNotContain("1000000002");
        });

        // Verify GET /api/v1/transfers/{id} and /xray
        mvc.perform(get("/api/v1/transfers/{id}", transferId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transferId").value(transferId))
                .andExpect(jsonPath("$.status").value("SUCCESS"));

        mvc.perform(get("/api/v1/transfers/{id}/xray", transferId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transfer.status").value("SUCCESS"))
                .andExpect(jsonPath("$.idempotency.status").value("COMPLETED"))
                .andExpect(jsonPath("$.idempotency.responseCode").value(200))
                .andExpect(jsonPath("$.outboxEvents.length()").value(3));
    }

    @Test
    void transfer_reusedIdempotencyKey_replaysOrRejects422() throws Exception {
        String idemKey = UUID.randomUUID().toString();
        String payload = """
                {
                  "fromAccount": "1000000001",
                  "toAccount": "1000000002",
                  "amount": 100000.00,
                  "currency": "VND"
                }
                """;

        MvcResult first = mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", idemKey)
                        .header("X-User-Id", "user-002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn();

        // Replay with identical payload -> 200 OK + X-Idempotent-Replayed: true, Core called once
        MvcResult replayed = mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", idemKey)
                        .header("X-User-Id", "user-002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Idempotent-Replayed", "true"))
                .andReturn();

        assertThat(objectMapper.readTree(replayed.getResponse().getContentAsString()))
                .isEqualTo(objectMapper.readTree(first.getResponse().getContentAsString()));
        assertThat(coreCallCount.get()).isEqualTo(1);

        // Reuse same key with different amount -> 422 IDEMPOTENCY_KEY_REUSED
        mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", idemKey)
                        .header("X-User-Id", "user-002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fromAccount": "1000000001",
                                  "toAccount": "1000000002",
                                  "amount": 200000.00,
                                  "currency": "VND"
                                }
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void transfer_insufficientFunds_returns422AndKeepsBreakerClosed() throws Exception {
        stubBehavior.set(StubBehavior.INSUFFICIENT_FUNDS);

        for (int i = 0; i < 10; i++) {
            mvc.perform(post("/api/v1/transfers")
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .header("X-User-Id", "user-003")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "fromAccount": "1000000005",
                                      "toAccount": "1000000001",
                                      "amount": 60000000.00,
                                      "currency": "VND"
                                    }
                                    """))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
        }

        assertThat(coreTransferCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void transfer_timeoutAfterDebit_returns202PendingVerify() throws Exception {
        stubBehavior.set(StubBehavior.TIMEOUT_800MS);

        MvcResult result = mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("X-User-Id", "user-004")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fromAccount": "1000000003",
                                  "toAccount": "1000000004",
                                  "amount": 500000.00,
                                  "currency": "VND"
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_VERIFY"))
                .andExpect(jsonPath("$.transferId").isNotEmpty())
                .andReturn();

        String transferId = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("transferId").asString();
        Transfer saved = transferRepository.findById(transferId).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(TransferStatus.PENDING_VERIFY);
        assertThat(saved.getNextCheckAt()).isNotNull();

        List<OutboxEvent> events = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferId);
        assertThat(events).extracting(OutboxEvent::getEventType)
                .containsExactly("TRANSFER_INITIATED", "TRANSFER_PENDING_VERIFY", "TRANSFER_AUDIT_RECORD");
    }

    @Test
    void transfer_coreDown_tripsCircuitBreakerAndFailsFast503() throws Exception {
        stubBehavior.set(StubBehavior.CORE_DOWN_503);

        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/transfers")
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .header("X-User-Id", "user-005")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "fromAccount": "1000000001",
                                      "toAccount": "1000000002",
                                      "amount": 100000.00,
                                      "currency": "VND"
                                    }
                                    """))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "10"))
                    .andExpect(jsonPath("$.code").value("CORE_UNAVAILABLE"));
        }

        assertThat(coreTransferCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int callsBeforeOpen = coreCallCount.get();

        // Next call fails fast with CORE_CIRCUIT_OPEN and does NOT hit Core stub
        String openKey = UUID.randomUUID().toString();
        mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", openKey)
                        .header("X-User-Id", "user-005")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fromAccount": "1000000001",
                                  "toAccount": "1000000002",
                                  "amount": 100000.00,
                                  "currency": "VND"
                                }
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "10"))
                .andExpect(jsonPath("$.code").value("CORE_CIRCUIT_OPEN"));

        assertThat(coreCallCount.get()).isEqualTo(callsBeforeOpen);

        // Reusing openKey replays the stored COMPLETED (503) response per Section 12 decision #2
        mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", openKey)
                        .header("X-User-Id", "user-005")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fromAccount": "1000000001",
                                  "toAccount": "1000000002",
                                  "amount": 100000.00,
                                  "currency": "VND"
                                }
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("X-Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.code").value("CORE_CIRCUIT_OPEN"));
    }

    @Test
    void transfer_20ParallelSameKey_debitedExactlyOnce() throws Exception {
        stubBehavior.set(StubBehavior.SLOW_150MS_SUCCESS);
        String sharedKey = UUID.randomUUID().toString();
        int threads = 20;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return mvc.perform(post("/api/v1/transfers")
                                    .header("Idempotency-Key", sharedKey)
                                    .header("X-User-Id", "user-concurrent")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("""
                                            {
                                              "fromAccount": "1000000004",
                                              "toAccount": "1000000002",
                                              "amount": 250000.00,
                                              "currency": "VND"
                                            }
                                            """))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statuses.add(f.get(15, TimeUnit.SECONDS));
            }
            assertThat(statuses).allSatisfy(code -> assertThat(code).isIn(200, 409));
            assertThat(statuses).contains(200);
        }

        assertThat(coreCallCount.get()).isEqualTo(1);
    }

    private static void handleCoreTransfer(HttpExchange exchange) throws IOException {
        coreCallCount.incrementAndGet();
        String externalRef = exchange.getRequestHeaders().getFirst("X-External-Ref");
        StubBehavior behavior = stubBehavior.get();

        if (behavior == StubBehavior.TIMEOUT_800MS) {
            sleepQuietly(800);
        } else if (behavior == StubBehavior.SLOW_150MS_SUCCESS) {
            sleepQuietly(150);
        }

        int status;
        String responseJson;
        switch (behavior) {
            case INSUFFICIENT_FUNDS -> {
                status = 422;
                responseJson = """
                        {"status":422,"code":"CORE_INSUFFICIENT_FUNDS","detail":"Insufficient funds on core account"}
                        """;
            }
            case CORE_DOWN_503 -> {
                status = 503;
                responseJson = """
                        {"status":503,"code":"CORE_SYSTEM_UNAVAILABLE","detail":"Core down"}
                        """;
            }
            default -> {
                status = 200;
                responseJson = """
                        {
                          "coreTxnId": "CORE-01JEX5K9R8M2N4P6Q8S0T2V4W6",
                          "externalRef": "%s",
                          "fromAccount": "1000000001",
                          "toAccount": "1000000002",
                          "amount": 1500000.00,
                          "currency": "VND",
                          "status": "POSTED",
                          "processedAt": "%s",
                          "idempotentReplay": false
                        }
                        """.formatted(externalRef, Instant.now());
            }
        }

        byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", status >= 400 ? "application/problem+json" : "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
