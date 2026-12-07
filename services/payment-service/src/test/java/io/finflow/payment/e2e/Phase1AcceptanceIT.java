package io.finflow.payment.e2e;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.OutboxStatus;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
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
 * End-to-end Phase 1 Acceptance Test Harness (Tests 1-8 from docs/specs/phase-1-spec.md Section 11).
 * Runs real payment-service + real mock-core-esb + Testcontainers (payment_db, core_db, Redis 7).
 * Test 9 (HikariCP pool size = 2) lives in {@link Phase1HikariPoolIT}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Phase1AcceptanceIT {

    private static final Phase1E2EEnvironment ENV = Phase1E2EEnvironment.getInstance();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    @LocalServerPort
    int paymentPort;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    TransferRepository transferRepository;

    @Autowired
    OutboxEventRepository outboxEventRepository;

    @Autowired
    CircuitBreaker coreTransferCircuitBreaker;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        ENV.registerPaymentProperties(registry);
        registry.add("finflow.maker-checker.enabled", () -> "false");
        registry.add("finflow.reconciler.enabled", () -> "false");
        registry.add("finflow.outbox.enabled", () -> "false");
    }

    @BeforeEach
    void setUp() throws Exception {
        ENV.setChaosConfig("NORMAL", 0);
        ENV.resetCoreAccountsToSeed();
        coreTransferCircuitBreaker.reset();
    }

    @AfterEach
    void tearDown() throws Exception {
        ENV.setChaosConfig("NORMAL", 0);
        assertThat(ENV.countDuplicateCoreLedgerEntries())
                .as("Invariant: zero duplicate core_ledger_entry per external_ref")
                .isZero();
    }

    /**
     * Acceptance Test #1: Happy Path Transfer.
     */
    @Test
    void transfer_validRequest_succeedsAndWritesOutbox() throws Exception {
        BigDecimal totalBefore = ENV.getTotalCoreBalance();
        String idemKey = UUID.randomUUID().toString();

        HttpResponse<String> resp = postPaymentTransfer(
                idemKey, "user-at-1", "1000000001", "1000000002", new BigDecimal("1500000.00"), "Acceptance test #1"
        );

        assertThat(resp.statusCode()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(resp.body());
        String transferId = body.get("transferId").asString();
        assertThat(body.get("status").asString()).isEqualTo("SUCCESS");
        assertThat(body.get("coreTxnId").asString()).startsWith("CORE-");

        // Verify core_db balances & exactly 1 ledger entry
        assertThat(ENV.getCoreBalance("1000000001")).isEqualByComparingTo("498500000.00");
        assertThat(ENV.getCoreBalance("1000000002")).isEqualByComparingTo("501500000.00");
        assertThat(ENV.countCoreLedgerByExternalRef(transferId)).isEqualTo(1);
        assertThat(ENV.getTotalCoreBalance()).isEqualByComparingTo(totalBefore);

        // Verify payment_db outbox_event has 3 NEW rows
        List<OutboxEvent> events = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferId);
        assertThat(events).hasSize(3);
        assertThat(events).allSatisfy(ev -> assertThat(ev.getStatus()).isEqualTo(OutboxStatus.NEW));
        assertThat(events).extracting(OutboxEvent::getEventType)
                .containsExactly("TRANSFER_INITIATED", "TRANSFER_COMPLETED", "TRANSFER_AUDIT_RECORD");
    }

    /**
     * Acceptance Test #2: Idempotency Replay & Payload Mismatch (422).
     */
    @Test
    void transfer_reusedIdempotencyKey_replaysOrRejects422() throws Exception {
        String keyK1 = UUID.randomUUID().toString();
        BigDecimal fromBefore = ENV.getCoreBalance("1000000001");

        HttpResponse<String> first = postPaymentTransfer(
                keyK1, "user-at-2", "1000000001", "1000000002", new BigDecimal("100000.00"), "Idem test"
        );
        assertThat(first.statusCode()).isEqualTo(200);
        JsonNode firstJson = objectMapper.readTree(first.body());
        String transferId = firstJson.get("transferId").asString();
        String coreTxnId = firstJson.get("coreTxnId").asString();

        // (a) Replay with identical payload -> 200 OK + X-Idempotent-Replayed: true, no extra debit
        HttpResponse<String> replayed = postPaymentTransfer(
                keyK1, "user-at-2", "1000000001", "1000000002", new BigDecimal("100000.00"), "Idem test"
        );
        assertThat(replayed.statusCode()).isEqualTo(200);
        assertThat(replayed.headers().firstValue("X-Idempotent-Replayed")).contains("true");
        JsonNode replayJson = objectMapper.readTree(replayed.body());
        assertThat(replayJson.get("transferId").asString()).isEqualTo(transferId);
        assertThat(replayJson.get("coreTxnId").asString()).isEqualTo(coreTxnId);
        assertThat(ENV.getCoreBalance("1000000001")).isEqualByComparingTo(fromBefore.subtract(new BigDecimal("100000.00")));
        assertThat(ENV.countCoreLedgerByExternalRef(transferId)).isEqualTo(1);

        // (b) Reuse same key with different amount -> 422 IDEMPOTENCY_KEY_REUSED
        HttpResponse<String> mismatch = postPaymentTransfer(
                keyK1, "user-at-2", "1000000001", "1000000002", new BigDecimal("200000.00"), "Idem test"
        );
        assertThat(mismatch.statusCode()).isEqualTo(422);
        JsonNode mismatchJson = objectMapper.readTree(mismatch.body());
        assertThat(mismatchJson.get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    /**
     * Acceptance Test #3: Core Business Rejection Does Not Trip Circuit Breaker.
     */
    @Test
    void transfer_insufficientFunds_returns422AndKeepsBreakerClosed() throws Exception {
        BigDecimal balanceBefore = ENV.getCoreBalance("1000000005");
        assertThat(balanceBefore).isEqualByComparingTo("50000000.00");

        for (int i = 0; i < 10; i++) {
            HttpResponse<String> resp = postPaymentTransfer(
                    UUID.randomUUID().toString(),
                    "user-at-3",
                    "1000000005",
                    "1000000001",
                    new BigDecimal("60000000.00"),
                    "Insufficient funds #" + i
            );
            assertThat(resp.statusCode()).isEqualTo(422);
            JsonNode body = objectMapper.readTree(resp.body());
            assertThat(body.get("code").asString()).isEqualTo("INSUFFICIENT_FUNDS");

            String transferId = body.get("transferId").asString();
            Transfer saved = transferRepository.findById(transferId).orElseThrow();
            assertThat(saved.getStatus()).isEqualTo(TransferStatus.FAILED);
        }

        assertThat(ENV.getCoreBalance("1000000005")).isEqualByComparingTo(balanceBefore);
        assertThat(coreTransferCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    /**
     * Acceptance Test #4: 20 Parallel Requests Sharing One Idempotency-Key -> Debited Exactly Once.
     */
    @Test
    void transfer_20ParallelSameKey_debitedExactlyOnce() throws Exception {
        BigDecimal fromBefore = ENV.getCoreBalance("1000000001");
        BigDecimal totalBefore = ENV.getTotalCoreBalance();
        BigDecimal amount = new BigDecimal("1000000.00");
        String sharedKeyK2 = UUID.randomUUID().toString();
        int threads = 20;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postPaymentTransfer(
                            sharedKeyK2, "user-at-4", "1000000001", "1000000002", amount, "20 parallel same key"
                    );
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int freshSuccessCount = 0;
            int replayedSuccessCount = 0;
            int conflict409Count = 0;
            String winningTransferId = null;

            for (Future<HttpResponse<String>> f : futures) {
                HttpResponse<String> resp = f.get(20, TimeUnit.SECONDS);
                if (resp.statusCode() == 200) {
                    JsonNode json = objectMapper.readTree(resp.body());
                    String tid = json.get("transferId").asString();
                    if (winningTransferId == null) {
                        winningTransferId = tid;
                    } else {
                        assertThat(tid).isEqualTo(winningTransferId);
                    }
                    boolean replayed = resp.headers().firstValue("X-Idempotent-Replayed")
                            .map("true"::equals)
                            .orElse(false);
                    if (replayed) {
                        replayedSuccessCount++;
                    } else {
                        freshSuccessCount++;
                    }
                } else if (resp.statusCode() == 409) {
                    JsonNode json = objectMapper.readTree(resp.body());
                    assertThat(json.get("code").asString())
                            .isIn("IDEMPOTENCY_IN_PROGRESS", "ACCOUNT_LOCK_CONTENTION");
                    conflict409Count++;
                } else {
                    throw new AssertionError("Unexpected status " + resp.statusCode() + ": " + resp.body());
                }
            }

            assertThat(freshSuccessCount).isEqualTo(1);
            assertThat(freshSuccessCount + replayedSuccessCount + conflict409Count).isEqualTo(threads);
            assertThat(winningTransferId).isNotNull();
            assertThat(ENV.getCoreBalance("1000000001")).isEqualByComparingTo(fromBefore.subtract(amount));
            assertThat(ENV.countCoreLedgerByExternalRef(winningTransferId)).isEqualTo(1);
            assertThat(ENV.getTotalCoreBalance()).isEqualByComparingTo(totalBefore);
        }
    }

    /**
     * Acceptance Test #5: 20 Parallel Requests Different Keys Exceeding Balance -> Never Negative.
     */
    @Test
    void transfer_20ParallelDifferentKeys_neverNegativeBalance() throws Exception {
        BigDecimal initialBalance = new BigDecimal("10000000.00");
        ENV.setCoreBalance("1000000005", initialBalance);
        BigDecimal totalBefore = ENV.getTotalCoreBalance();
        BigDecimal amount = new BigDecimal("1000000.00");
        int threads = 20;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                String idemKey = UUID.randomUUID().toString();
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postPaymentTransfer(
                            idemKey, "user-at-5", "1000000005", "1000000002", amount, "Concurrent debit"
                    );
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int successCount = 0;
            for (Future<HttpResponse<String>> f : futures) {
                HttpResponse<String> resp = f.get(20, TimeUnit.SECONDS);
                if (resp.statusCode() == 200) {
                    successCount++;
                } else if (resp.statusCode() == 422) {
                    assertThat(objectMapper.readTree(resp.body()).get("code").asString())
                            .isEqualTo("INSUFFICIENT_FUNDS");
                } else if (resp.statusCode() == 409) {
                    assertThat(objectMapper.readTree(resp.body()).get("code").asString())
                            .isEqualTo("ACCOUNT_LOCK_CONTENTION");
                } else {
                    throw new AssertionError("Unexpected status " + resp.statusCode() + ": " + resp.body());
                }
            }

            BigDecimal finalBalance = ENV.getCoreBalance("1000000005");
            assertThat(successCount).isBetween(1, 10);
            assertThat(finalBalance).isGreaterThanOrEqualTo(BigDecimal.ZERO);
            assertThat(initialBalance.subtract(finalBalance))
                    .isEqualByComparingTo(amount.multiply(BigDecimal.valueOf(successCount)));
            assertThat(ENV.getTotalCoreBalance()).isEqualByComparingTo(totalBefore);
        }
    }

    /**
     * Acceptance Test #6: Bidirectional Deadlock Avoidance (20 A->B + 20 B->A in parallel).
     */
    @Test
    void coreTransfer_parallelReverseTransfers_zeroDeadlocksAndSumInvariant() throws Exception {
        BigDecimal balanceA = new BigDecimal("100000000.00");
        BigDecimal balanceB = new BigDecimal("100000000.00");
        ENV.setCoreBalance("1000000003", balanceA);
        ENV.setCoreBalance("1000000004", balanceB);
        BigDecimal amount = new BigDecimal("100000.00");
        int perDirection = 20;

        CountDownLatch ready = new CountDownLatch(perDirection * 2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < perDirection; i++) {
                String refAB = UlidCreator.getMonotonicUlid().toString();
                String refBA = UlidCreator.getMonotonicUlid().toString();
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return ENV.postCoreTransferDirect(refAB, "1000000003", "1000000004", amount, "A->B");
                }));
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return ENV.postCoreTransferDirect(refBA, "1000000004", "1000000003", amount, "B->A");
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<HttpResponse<String>> f : futures) {
                HttpResponse<String> resp = f.get(20, TimeUnit.SECONDS);
                assertThat(resp.statusCode())
                        .as("Zero deadlocks expected; body=%s", resp.body())
                        .isEqualTo(200);
            }
        }

        BigDecimal finalA = ENV.getCoreBalance("1000000003");
        BigDecimal finalB = ENV.getCoreBalance("1000000004");
        assertThat(finalA.add(finalB)).isEqualByComparingTo("200000000.00");
        assertThat(finalA).isEqualByComparingTo(balanceA);
        assertThat(finalB).isEqualByComparingTo(balanceB);
    }

    /**
     * Acceptance Test #7: Chaos TIMEOUT_AFTER_DEBIT -> 202 Accepted (PENDING_VERIFY) & Core Committed.
     */
    @Test
    void transfer_timeoutAfterDebit_returns202PendingVerifyAndCoreCommitted() throws Exception {
        ENV.setChaosConfig("TIMEOUT_AFTER_DEBIT", 5000);

        HttpResponse<String> resp = postPaymentTransfer(
                UUID.randomUUID().toString(),
                "user-at-7",
                "1000000001",
                "1000000002",
                new BigDecimal("750000.00"),
                "Chaos timeout after debit"
        );

        assertThat(resp.statusCode()).isEqualTo(202);
        JsonNode body = objectMapper.readTree(resp.body());
        String transferId = body.get("transferId").asString();
        assertThat(body.get("status").asString()).isEqualTo("PENDING_VERIFY");

        Transfer saved = transferRepository.findById(transferId).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(TransferStatus.PENDING_VERIFY);
        assertThat(saved.getNextCheckAt()).isNotNull();

        List<OutboxEvent> events = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferId);
        assertThat(events).extracting(OutboxEvent::getEventType)
                .containsExactly("TRANSFER_INITIATED", "TRANSFER_PENDING_VERIFY", "TRANSFER_AUDIT_RECORD");

        // Core inquiry immediately confirms money WAS debited and committed (POSTED)
        HttpResponse<String> inquiry = ENV.getCoreTransferByRef(transferId);
        assertThat(inquiry.statusCode()).isEqualTo(200);
        JsonNode inquiryJson = objectMapper.readTree(inquiry.body());
        assertThat(inquiryJson.get("status").asString()).isEqualTo("POSTED");
        assertThat(inquiryJson.get("externalRef").asString()).isEqualTo(transferId);
    }

    /**
     * Acceptance Test #8: Chaos CORE_DOWN -> Circuit Breaker Trips to OPEN & Fails Fast < 50ms.
     */
    @Test
    void transfer_coreDown_tripsCircuitBreakerAndFailsFast503() throws Exception {
        ENV.setChaosConfig("CORE_DOWN", 0);

        // 5 consecutive 503 failures exceed minimumNumberOfCalls=5 (100% failure rate >= 50%)
        for (int i = 0; i < 5; i++) {
            HttpResponse<String> resp = postPaymentTransfer(
                    UUID.randomUUID().toString(),
                    "user-at-8",
                    "1000000001",
                    "1000000002",
                    new BigDecimal("100000.00"),
                    "Core down #" + i
            );
            assertThat(resp.statusCode()).isEqualTo(503);
            assertThat(resp.headers().firstValue("Retry-After")).isPresent();
            assertThat(objectMapper.readTree(resp.body()).get("code").asString()).isEqualTo("CORE_UNAVAILABLE");
        }

        assertThat(coreTransferCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        long coreCallsBeforeOpenRequest = ENV.getCorePostTransfersRequestCount();

        // Next request must fail-fast (< 50ms) with 503 CORE_CIRCUIT_OPEN without hitting mock-core-esb
        long startNanos = System.nanoTime();
        HttpResponse<String> openResp = postPaymentTransfer(
                UUID.randomUUID().toString(),
                "user-at-8",
                "1000000001",
                "1000000002",
                new BigDecimal("100000.00"),
                "Fail-fast circuit open"
        );
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(openResp.statusCode()).isEqualTo(503);
        assertThat(openResp.headers().firstValue("Retry-After")).isPresent();
        JsonNode openJson = objectMapper.readTree(openResp.body());
        assertThat(openJson.get("code").asString()).isEqualTo("CORE_CIRCUIT_OPEN");
        assertThat(elapsedMs)
                .as("CircuitBreaker OPEN request should fail-fast in < 50ms (observed %dms)", elapsedMs)
                .isLessThan(50L);

        String transferId = openJson.get("transferId").asString();
        Transfer saved = transferRepository.findById(transferId).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(saved.getFailCode()).isEqualTo("CORE_CIRCUIT_OPEN");

        assertThat(ENV.getCorePostTransfersRequestCount())
                .as("No HTTP call should reach mock-core-esb while CircuitBreaker is OPEN")
                .isEqualTo(coreCallsBeforeOpenRequest);
    }

    private HttpResponse<String> postPaymentTransfer(
            String idemKey,
            String userId,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String description
    ) throws Exception {
        String payload = """
                {
                  "fromAccount": "%s",
                  "toAccount": "%s",
                  "amount": %s,
                  "currency": "VND",
                  "description": "%s"
                }
                """.formatted(fromAccount, toAccount, amount.toPlainString(), description);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + paymentPort + "/api/v1/transfers"))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", idemKey)
                .header("X-User-Id", userId)
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }
}
