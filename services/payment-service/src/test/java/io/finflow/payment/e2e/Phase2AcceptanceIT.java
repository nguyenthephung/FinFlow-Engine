package io.finflow.payment.e2e;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.payment.application.ReconcilerRunSummary;
import io.finflow.payment.application.ReconcilerService;
import io.finflow.payment.domain.IdempotencyKey;
import io.finflow.payment.domain.IdempotencyKeyId;
import io.finflow.payment.domain.IdempotencyStatus;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferApproval;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.IdempotencyKeyRepository;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferApprovalRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end Phase 2 Acceptance Test Harness (Tests 1-8 from docs/specs/phase-2-spec.md Section 11).
 * Runs real payment-service + real mock-core-esb + Testcontainers (PostgreSQL 16 payment_db,
 * PostgreSQL 16 core_db, Redis 7).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Phase2AcceptanceIT {

    private static final Phase1E2EEnvironment ENV = Phase1E2EEnvironment.getInstance();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    @LocalServerPort
    int paymentPort;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate paymentJdbc;

    @Autowired
    TransferRepository transferRepository;

    @Autowired
    IdempotencyKeyRepository idempotencyKeyRepository;

    @Autowired
    OutboxEventRepository outboxEventRepository;

    @Autowired
    TransferApprovalRepository transferApprovalRepository;

    @Autowired
    ReconcilerService reconcilerService;

    @Autowired
    CircuitBreaker coreTransferCircuitBreaker;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        ENV.registerPaymentProperties(registry);
        // Disable background scheduler so tests deterministically trigger reconciler cycles
        registry.add("finflow.reconciler.enabled", () -> "false");
        registry.add("finflow.outbox.enabled", () -> "false");
        registry.add("finflow.reconciler.max-attempts", () -> "3");
        registry.add("finflow.reconciler.backoff-seconds", () -> "0,0,0");
        registry.add("finflow.reconciler.not-found-grace-seconds", () -> "5");
        registry.add("finflow.reconciler.retry.max-attempts", () -> "2");
        registry.add("finflow.reconciler.retry.initial-interval-ms", () -> "10");
        registry.add("finflow.maker-checker.enabled", () -> "true");
        registry.add("finflow.maker-checker.threshold-vnd", () -> "50000000.00");
    }

    @BeforeEach
    void setUp() throws Exception {
        ENV.setChaosConfig("NORMAL", 0);
        ENV.resetCoreAccountsToSeed();
        coreTransferCircuitBreaker.reset();
        // Ensure no leftover due transfers from prior tests interfere with Reconciler assertions
        paymentJdbc.update("""
                UPDATE transfer
                SET next_check_at = NULL
                WHERE status IN ('PENDING_VERIFY', 'PROCESSING')
                  AND next_check_at IS NOT NULL
                """);
    }

    @AfterEach
    void tearDown() throws Exception {
        ENV.setChaosConfig("NORMAL", 0);
        assertThat(ENV.countDuplicateCoreLedgerEntries())
                .as("Invariant: zero duplicate core_ledger_entry per external_ref")
                .isZero();
    }

    /**
     * Acceptance Test #1: Chaos TIMEOUT_AFTER_DEBIT -> Reconciler auto-recovers PENDING_VERIFY to SUCCESS.
     */
    @Test
    void reconciler_timeoutAfterDebit_recoversPendingVerifyToSuccess() throws Exception {
        BigDecimal fromBefore = ENV.getCoreBalance("1000000001");
        BigDecimal totalBefore = ENV.getTotalCoreBalance();
        BigDecimal amount = new BigDecimal("750000.00");
        UUID idemKey = UUID.randomUUID();
        String userId = "user-p2-at1";

        // Given: mock-core-esb commits debit then sleeps 5000ms (> 3000ms read timeout)
        ENV.setChaosConfig("TIMEOUT_AFTER_DEBIT", 5000);
        HttpResponse<String> resp = postPaymentTransfer(
                idemKey.toString(), userId, "1000000001", "1000000002", amount, "Phase 2 AT#1 timeout after debit"
        );
        assertThat(resp.statusCode()).isEqualTo(202);
        JsonNode pendingBody = objectMapper.readTree(resp.body());
        String transferId = pendingBody.get("transferId").asString();
        assertThat(pendingBody.get("status").asString()).isEqualTo("PENDING_VERIFY");

        // Core already debited once
        assertThat(ENV.countCoreLedgerByExternalRef(transferId)).isEqualTo(1);
        assertThat(ENV.getCoreBalance("1000000001")).isEqualByComparingTo(fromBefore.subtract(amount));

        // When: switch Core back to NORMAL, make transfer immediately due, and trigger Reconciler API
        ENV.setChaosConfig("NORMAL", 0);
        paymentJdbc.update(
                "UPDATE transfer SET next_check_at = now() - interval '10 seconds' WHERE id = ?",
                transferId
        );
        HttpResponse<String> reconResp = postReconcilerRunOnce("ops-test-1");
        assertThat(reconResp.statusCode()).isEqualTo(200);
        JsonNode summary = objectMapper.readTree(reconResp.body());
        assertThat(summary.get("claimed").asInt()).isEqualTo(1);
        assertThat(summary.get("resolvedSuccess").asInt()).isEqualTo(1);

        // Then: transfer settled to SUCCESS with matching coreTxnId, outbox events written, zero duplicate debit
        Transfer settled = transferRepository.findById(transferId).orElseThrow();
        assertThat(settled.getStatus()).isEqualTo(TransferStatus.SUCCESS);
        assertThat(settled.getCoreTxnId()).startsWith("CORE-");
        assertThat(settled.getNextCheckAt()).isNull();

        IdempotencyKey savedIdem = idempotencyKeyRepository.findById(new IdempotencyKeyId(userId, idemKey))
                .orElseThrow();
        assertThat(savedIdem.getStatus()).isEqualTo(IdempotencyStatus.COMPLETED);
        assertThat(savedIdem.getResponseCode()).isEqualTo(200);
        assertThat(savedIdem.getResponseBody()).contains("\"SUCCESS\"").contains(settled.getCoreTxnId());

        List<OutboxEvent> events = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferId);
        assertThat(events).extracting(OutboxEvent::getEventType)
                .contains("TRANSFER_INITIATED", "TRANSFER_PENDING_VERIFY", "TRANSFER_COMPLETED", "TRANSFER_AUDIT_RECORD");
        assertThat(events)
                .anySatisfy(ev -> {
                    assertThat(ev.getTopic()).isEqualTo("audit.events");
                    assertThat(ev.getPayload()).contains("SYSTEM_RECONCILER").contains("TRANSFER_RECONCILED");
                    assertThat(ev.getPayload()).contains("****0001").doesNotContain("1000000001");
                });

        // Money invariants: debited exactly once, total balance unchanged
        assertThat(ENV.countCoreLedgerByExternalRef(transferId)).isEqualTo(1);
        assertThat(ENV.getCoreBalance("1000000001")).isEqualByComparingTo(fromBefore.subtract(amount));
        assertThat(ENV.getTotalCoreBalance()).isEqualByComparingTo(totalBefore);
    }

    /**
     * Acceptance Test #2: Stale PROCESSING crash recovery (both POSTED -> SUCCESS + idem 200, and 404 -> FAILED + idem 503).
     */
    @Test
    void reconciler_staleProcessing_recoversBothPostedAndNotFound() throws Exception {
        String postedTransferId = UlidCreator.getMonotonicUlid().toString();
        String missingTransferId = UlidCreator.getMonotonicUlid().toString();
        UUID postedIdemKey = UUID.randomUUID();
        UUID missingIdemKey = UUID.randomUUID();
        String userId = "user-p2-at2";
        BigDecimal amount = new BigDecimal("500000.00");

        // Post transfer A directly to Core to simulate crash between Core commit and payment TX2
        HttpResponse<String> coreResp = ENV.postCoreTransferDirect(
                postedTransferId, "1000000001", "1000000002", amount, "Crash recovery A"
        );
        assertThat(coreResp.statusCode()).isEqualTo(200);
        String expectedCoreTxnId = objectMapper.readTree(coreResp.body()).get("coreTxnId").asString();

        Instant staleCreatedAt = Instant.now().minusSeconds(60);
        Instant dueAt = Instant.now().minusSeconds(30);
        insertStaleProcessingTransfer(postedTransferId, userId, postedIdemKey, "1000000001", "1000000002", amount, staleCreatedAt, dueAt);
        insertStaleProcessingTransfer(missingTransferId, userId, missingIdemKey, "1000000001", "1000000002", amount, staleCreatedAt, dueAt);

        // When: trigger Reconciler
        HttpResponse<String> reconResp = postReconcilerRunOnce("ops-test-2");
        assertThat(reconResp.statusCode()).isEqualTo(200);
        JsonNode summary = objectMapper.readTree(reconResp.body());
        assertThat(summary.get("claimed").asInt()).isEqualTo(2);
        assertThat(summary.get("resolvedSuccess").asInt()).isEqualTo(1);
        assertThat(summary.get("resolvedFailed").asInt()).isEqualTo(1);

        // Then: Transfer A -> SUCCESS & idempotency_key COMPLETED (200)
        Transfer transferA = transferRepository.findById(postedTransferId).orElseThrow();
        assertThat(transferA.getStatus()).isEqualTo(TransferStatus.SUCCESS);
        assertThat(transferA.getCoreTxnId()).isEqualTo(expectedCoreTxnId);

        IdempotencyKey idemA = idempotencyKeyRepository.findById(new IdempotencyKeyId(userId, postedIdemKey)).orElseThrow();
        assertThat(idemA.getStatus()).isEqualTo(IdempotencyStatus.COMPLETED);
        assertThat(idemA.getResponseCode()).isEqualTo(200);
        assertThat(idemA.getResponseBody()).contains("\"SUCCESS\"").contains(expectedCoreTxnId);

        // Then: Transfer B -> FAILED (CRASH_RECOVERY_NOT_FOUND) & idempotency_key COMPLETED (503)
        Transfer transferB = transferRepository.findById(missingTransferId).orElseThrow();
        assertThat(transferB.getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(transferB.getFailCode()).isEqualTo("CRASH_RECOVERY_NOT_FOUND");

        IdempotencyKey idemB = idempotencyKeyRepository.findById(new IdempotencyKeyId(userId, missingIdemKey)).orElseThrow();
        assertThat(idemB.getStatus()).isEqualTo(IdempotencyStatus.COMPLETED);
        assertThat(idemB.getResponseCode()).isEqualTo(503);
        assertThat(idemB.getResponseBody()).contains("CRASH_RECOVERY_NOT_FOUND");
    }

    /**
     * Acceptance Test #3: Chaos CORE_DOWN -> max attempts -> MANUAL_REVIEW -> Operator resolves to FAILED & SUCCESS.
     */
    @Test
    void reconciler_coreDownMaxAttempts_escalatesToManualReviewAndOperatorResolves() throws Exception {
        String transferIdFail = UlidCreator.getMonotonicUlid().toString();
        String transferIdSuccess = UlidCreator.getMonotonicUlid().toString();
        Instant createdAt = Instant.now().minusSeconds(60);
        Instant dueAt = Instant.now().minusSeconds(10);

        insertPendingVerifyTransfer(transferIdFail, "user-p2-at3", UUID.randomUUID(), "1000000001", "1000000002",
                new BigDecimal("200000.00"), createdAt, dueAt);
        insertPendingVerifyTransfer(transferIdSuccess, "user-p2-at3", UUID.randomUUID(), "1000000001", "1000000002",
                new BigDecimal("300000.00"), createdAt, dueAt);

        // Given: Core is DOWN (503 on inquiry)
        ENV.setChaosConfig("CORE_DOWN", 0);

        // When: run 3 reconciler cycles (max-attempts = 3, backoff = [0,0,0])
        for (int attempt = 1; attempt <= 3; attempt++) {
            paymentJdbc.update(
                    "UPDATE transfer SET next_check_at = now() - interval '1 second' WHERE id IN (?, ?) AND status = 'PENDING_VERIFY'",
                    transferIdFail, transferIdSuccess
            );
            HttpResponse<String> reconResp = postReconcilerRunOnce("ops-test-3");
            assertThat(reconResp.statusCode()).isEqualTo(200);
        }

        // Then: both escalated to MANUAL_REVIEW with outbox TRANSFER_MANUAL_REVIEW
        Transfer escalated1 = transferRepository.findById(transferIdFail).orElseThrow();
        Transfer escalated2 = transferRepository.findById(transferIdSuccess).orElseThrow();
        assertThat(escalated1.getStatus()).isEqualTo(TransferStatus.MANUAL_REVIEW);
        assertThat(escalated1.getCheckAttempts()).isEqualTo(3);
        assertThat(escalated1.getFailCode()).isEqualTo("RECON_MAX_ATTEMPTS_EXCEEDED");
        assertThat(escalated2.getStatus()).isEqualTo(TransferStatus.MANUAL_REVIEW);
        assertThat(escalated2.getCheckAttempts()).isEqualTo(3);

        assertThat(outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferIdFail))
                .extracting(OutboxEvent::getEventType)
                .contains("TRANSFER_MANUAL_REVIEW");

        // Verify GET /api/v1/transfers/manual-review lists them
        HttpResponse<String> listResp = get("/api/v1/transfers/manual-review?page=0&size=20");
        assertThat(listResp.statusCode()).isEqualTo(200);
        assertThat(listResp.body()).contains(transferIdFail).contains(transferIdSuccess);

        // Operator resolves transfer 1 -> FAILED
        HttpResponse<String> resolveFailResp = postManualResolve(
                transferIdFail, "ops-01", "FAILED", null, "Confirmed not posted on core"
        );
        assertThat(resolveFailResp.statusCode()).isEqualTo(200);
        JsonNode failJson = objectMapper.readTree(resolveFailResp.body());
        assertThat(failJson.get("status").asString()).isEqualTo("FAILED");
        assertThat(failJson.get("failCode").asString()).isEqualTo("MANUAL_RESOLVED_FAILED");
        assertThat(outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferIdFail))
                .anySatisfy(ev -> {
                    assertThat(ev.getTopic()).isEqualTo("audit.events");
                    assertThat(ev.getPayload()).contains("ops-01").contains("TRANSFER_MANUAL_RESOLVED");
                });

        // Re-resolving already resolved transfer -> 409 Conflict
        HttpResponse<String> doubleResolveResp = postManualResolve(
                transferIdFail, "ops-01", "FAILED", null, "Duplicate manual resolve"
        );
        assertThat(doubleResolveResp.statusCode()).isEqualTo(409);
        assertThat(objectMapper.readTree(doubleResolveResp.body()).get("code").asString())
                .isEqualTo("INVALID_TRANSFER_STATE");

        // Operator resolves transfer 2 -> SUCCESS
        HttpResponse<String> resolveSuccessResp = postManualResolve(
                transferIdSuccess, "ops-02", "SUCCESS", "CORE-MANUAL-20261206", "Verified on Core Banking ledger"
        );
        assertThat(resolveSuccessResp.statusCode()).isEqualTo(200);
        JsonNode successJson = objectMapper.readTree(resolveSuccessResp.body());
        assertThat(successJson.get("status").asString()).isEqualTo("SUCCESS");
        assertThat(successJson.get("coreTxnId").asString()).isEqualTo("CORE-MANUAL-20261206");
        assertThat(outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferIdSuccess))
                .extracting(OutboxEvent::getEventType)
                .contains("TRANSFER_COMPLETED", "TRANSFER_AUDIT_RECORD");
    }

    /**
     * Acceptance Test #4: Concurrent Reconciler Workers (FOR UPDATE SKIP LOCKED) -> each transfer processed once.
     */
    @Test
    void reconciler_10ParallelWorkers_eachTransferProcessedOnce() throws Exception {
        int transferCount = 10;
        List<String> transferIds = new ArrayList<>();
        Instant createdAt = Instant.now().minusSeconds(60);
        Instant dueAt = Instant.now().minusSeconds(10);

        for (int i = 0; i < transferCount; i++) {
            String tid = UlidCreator.getMonotonicUlid().toString();
            HttpResponse<String> coreResp = ENV.postCoreTransferDirect(
                    tid, "1000000001", "1000000002", new BigDecimal("100000.00"), "Parallel recon #" + i
            );
            assertThat(coreResp.statusCode()).isEqualTo(200);
            insertPendingVerifyTransfer(tid, "user-p2-at4", UUID.randomUUID(), "1000000001", "1000000002",
                    new BigDecimal("100000.00"), createdAt, dueAt);
            transferIds.add(tid);
        }

        int workerCount = 10;
        CountDownLatch ready = new CountDownLatch(workerCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ReconcilerRunSummary>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < workerCount; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return reconcilerService.runOnce();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int totalClaimed = 0;
            int totalResolvedSuccess = 0;
            for (Future<ReconcilerRunSummary> f : futures) {
                ReconcilerRunSummary s = f.get(20, TimeUnit.SECONDS);
                totalClaimed += s.claimed();
                totalResolvedSuccess += s.resolvedSuccess();
            }

            // FOR UPDATE SKIP LOCKED + lease ensures zero duplicate claims across all 10 concurrent workers
            assertThat(totalClaimed).isEqualTo(transferCount);
            assertThat(totalResolvedSuccess).isEqualTo(transferCount);
        }

        for (String tid : transferIds) {
            Transfer t = transferRepository.findById(tid).orElseThrow();
            assertThat(t.getStatus()).isEqualTo(TransferStatus.SUCCESS);
            assertThat(t.getCoreTxnId()).startsWith("CORE-");

            long completedOutboxCount = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(tid).stream()
                    .filter(ev -> "TRANSFER_COMPLETED".equals(ev.getEventType()))
                    .count();
            assertThat(completedOutboxCount)
                    .as("Transfer %s must have exactly 1 TRANSFER_COMPLETED outbox event", tid)
                    .isEqualTo(1L);
        }
    }

    /**
     * Acceptance Test #5: Threshold enforcement (> 50,000,000.00 VND rejected with 422 APPROVAL_REQUIRED).
     */
    @Test
    void transfer_above50Million_rejectedWith422ApprovalRequired() throws Exception {
        long countBefore = transferRepository.count();

        // 50,000,000.01 -> 422 APPROVAL_REQUIRED
        HttpResponse<String> blocked = postPaymentTransfer(
                UUID.randomUUID().toString(),
                "user-p2-at5",
                "1000000001",
                "1000000002",
                new BigDecimal("50000000.01"),
                "Above threshold"
        );
        assertThat(blocked.statusCode()).isEqualTo(422);
        JsonNode blockedJson = objectMapper.readTree(blocked.body());
        assertThat(blockedJson.get("code").asString()).isEqualTo("APPROVAL_REQUIRED");
        assertThat(transferRepository.count()).isEqualTo(countBefore);

        // 50,000,000.00 (exact boundary) -> passes normally (200 OK)
        HttpResponse<String> allowed = postPaymentTransfer(
                UUID.randomUUID().toString(),
                "user-p2-at5",
                "1000000001",
                "1000000002",
                new BigDecimal("50000000.00"),
                "Exact threshold boundary"
        );
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(allowed.body()).get("status").asString()).isEqualTo("SUCCESS");
    }

    /**
     * Acceptance Test #6: Full Maker-Checker lifecycle DRAFT -> PENDING_APPROVAL -> RETURNED -> Edit -> Resubmit -> APPROVED -> Core POSTED.
     */
    @Test
    void approval_returnEditResubmitApprove_executesPhase1Transfer() throws Exception {
        BigDecimal fromBefore = ENV.getCoreBalance("1000000001");
        BigDecimal totalBefore = ENV.getTotalCoreBalance();
        BigDecimal amount = new BigDecimal("75000000.00");

        // 1. Maker creates DRAFT
        HttpResponse<String> createResp = postCreateApproval(
                "maker-01", "1000000001", "1000000002", amount, "Initial draft", false
        );
        assertThat(createResp.statusCode()).isEqualTo(201);
        JsonNode created = objectMapper.readTree(createResp.body());
        String approvalId = created.get("approvalId").asString();
        assertThat(created.get("status").asString()).isEqualTo("DRAFT");

        // 2. Maker submits -> PENDING_APPROVAL
        HttpResponse<String> submit1 = postApprovalAction(approvalId, "submit", "maker-01", null);
        assertThat(submit1.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(submit1.body()).get("status").asString()).isEqualTo("PENDING_APPROVAL");

        // 3. Checker returns -> RETURNED
        HttpResponse<String> returned = postApprovalAction(approvalId, "return", "checker-01", "Fix description");
        assertThat(returned.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(returned.body()).get("status").asString()).isEqualTo("RETURNED");

        // 4. Maker edits -> still RETURNED, updated description
        HttpResponse<String> edited = putUpdateApproval(
                approvalId, "maker-01", "1000000001", "1000000002", amount, "Updated invoice #INV-88"
        );
        assertThat(edited.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(edited.body()).get("description").asString()).isEqualTo("Updated invoice #INV-88");

        // 5. Maker resubmits -> PENDING_APPROVAL
        HttpResponse<String> submit2 = postApprovalAction(approvalId, "submit", "maker-01", null);
        assertThat(submit2.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(submit2.body()).get("status").asString()).isEqualTo("PENDING_APPROVAL");

        // 6. Checker approves -> 200 OK, APPROVED + Phase 1 transfer SUCCESS
        HttpResponse<String> approved = postApprovalAction(approvalId, "approve", "checker-01", "Verified invoice");
        assertThat(approved.statusCode()).isEqualTo(200);
        JsonNode approvedJson = objectMapper.readTree(approved.body());
        assertThat(approvedJson.path("approval").path("status").asString()).isEqualTo("APPROVED");
        String transferId = approvedJson.path("approval").path("transferId").asString();
        assertThat(transferId).isNotBlank();
        assertThat(approvedJson.path("transfer").path("status").asString()).isEqualTo("SUCCESS");
        assertThat(approvedJson.path("transfer").path("coreTxnId").asString()).startsWith("CORE-");

        // Verify Core balances and audit trail
        assertThat(ENV.getCoreBalance("1000000001")).isEqualByComparingTo(fromBefore.subtract(amount));
        assertThat(ENV.countCoreLedgerByExternalRef(transferId)).isEqualTo(1);
        assertThat(ENV.getTotalCoreBalance()).isEqualByComparingTo(totalBefore);

        List<OutboxEvent> auditEvents = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(approvalId);
        assertThat(auditEvents).extracting(OutboxEvent::getEventType)
                .containsExactly("APPROVAL_CREATED", "APPROVAL_SUBMITTED", "APPROVAL_RETURNED", "APPROVAL_SUBMITTED", "APPROVAL_APPROVED");
        assertThat(auditEvents).allSatisfy(ev ->
                assertThat(ev.getPayload()).contains("****0001").doesNotContain("1000000001"));
    }

    /**
     * Acceptance Test #7: Segregation of Duties — checkerId == makerId hard-blocked at Service (403) and PostgreSQL CHECK constraint.
     */
    @Test
    void approval_selfApproval_blocked403AndDbConstraint() throws Exception {
        HttpResponse<String> createResp = postCreateApproval(
                "maker-sod-01", "1000000001", "1000000002", new BigDecimal("60000000.00"), "SoD test", true
        );
        assertThat(createResp.statusCode()).isEqualTo(201);
        String approvalId = objectMapper.readTree(createResp.body()).get("approvalId").asString();

        // Same Maker tries approve, reject, return -> all 403 MAKER_CHECKER_SAME_USER
        for (String action : List.of("approve", "reject", "return")) {
            HttpResponse<String> resp = postApprovalAction(approvalId, action, "maker-sod-01", "Self decision");
            assertThat(resp.statusCode()).as("Action %s by maker must return 403", action).isEqualTo(403);
            assertThat(objectMapper.readTree(resp.body()).get("code").asString()).isEqualTo("MAKER_CHECKER_SAME_USER");
        }

        TransferApproval unchanged = transferApprovalRepository.findById(approvalId).orElseThrow();
        assertThat(unchanged.getStatus().name()).isEqualTo("PENDING_APPROVAL");
        assertThat(unchanged.getTransferId()).isNull();

        // Direct SQL attempt to set checker_id = maker_id must be rejected by chk_approval_checker_not_maker
        assertThatThrownBy(() -> paymentJdbc.update(
                "UPDATE transfer_approval SET checker_id = maker_id WHERE id = ?",
                approvalId
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    /**
     * Acceptance Test #8: Concurrency Test — 10 Checkers approve simultaneously via CountDownLatch -> exactly 1 wins (200), 9 get 409, Core debited once.
     */
    @Test
    void approval_10ParallelCheckers_onlyOneWinsAndDebitedOnce() throws Exception {
        BigDecimal fromBefore = ENV.getCoreBalance("1000000001");
        BigDecimal totalBefore = ENV.getTotalCoreBalance();
        BigDecimal amount = new BigDecimal("60000000.00");

        HttpResponse<String> createResp = postCreateApproval(
                "maker-race-01", "1000000001", "1000000002", amount, "Concurrent dual-checker race", true
        );
        assertThat(createResp.statusCode()).isEqualTo(201);
        String approvalId = objectMapper.readTree(createResp.body()).get("approvalId").asString();

        int checkers = 10;
        CountDownLatch ready = new CountDownLatch(checkers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 1; i <= checkers; i++) {
                String checkerId = "checker-" + String.format("%02d", i);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postApprovalAction(approvalId, "approve", checkerId, "Approve by " + checkerId);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int okCount = 0;
            int conflictCount = 0;
            String winningTransferId = null;

            for (Future<HttpResponse<String>> f : futures) {
                HttpResponse<String> resp = f.get(20, TimeUnit.SECONDS);
                if (resp.statusCode() == 200) {
                    okCount++;
                    JsonNode json = objectMapper.readTree(resp.body());
                    assertThat(json.path("approval").path("status").asString()).isEqualTo("APPROVED");
                    assertThat(json.path("transfer").path("status").asString()).isEqualTo("SUCCESS");
                    winningTransferId = json.path("approval").path("transferId").asString();
                } else if (resp.statusCode() == 409) {
                    conflictCount++;
                    String code = objectMapper.readTree(resp.body()).get("code").asString();
                    assertThat(code).isIn("APPROVAL_ALREADY_DECIDED", "APPROVAL_LOCK_CONTENTION");
                } else {
                    throw new AssertionError("Unexpected status " + resp.statusCode() + ": " + resp.body());
                }
            }

            assertThat(okCount).isEqualTo(1);
            assertThat(conflictCount).isEqualTo(checkers - 1);
            assertThat(winningTransferId).isNotBlank();
            assertThat(ENV.countCoreLedgerByExternalRef(winningTransferId)).isEqualTo(1);
            assertThat(ENV.getCoreBalance("1000000001")).isEqualByComparingTo(fromBefore.subtract(amount));
            assertThat(ENV.getTotalCoreBalance()).isEqualByComparingTo(totalBefore);
        }
    }

    // ---- Helpers ----

    private void insertStaleProcessingTransfer(
            String transferId,
            String userId,
            UUID idemKey,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            Instant createdAt,
            Instant nextCheckAt
    ) {
        paymentJdbc.update("""
                INSERT INTO idempotency_key (user_id, idem_key, request_hash, status, transfer_id, created_at, updated_at)
                VALUES (?, ?, ?, 'IN_PROGRESS', NULL, ?, ?)
                """,
                userId, idemKey, "hash-" + transferId, Timestamp.from(createdAt), Timestamp.from(createdAt)
        );
        paymentJdbc.update("""
                INSERT INTO transfer (
                    id, user_id, idem_key, from_account, to_account, amount, fee, currency,
                    description, status, check_attempts, next_check_at, version, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, 0.00, 'VND', 'Stale processing recovery', 'PROCESSING', 0, ?, 0, ?, ?)
                """,
                transferId, userId, idemKey, fromAccount, toAccount, amount,
                Timestamp.from(nextCheckAt), Timestamp.from(createdAt), Timestamp.from(createdAt)
        );
        paymentJdbc.update(
                "UPDATE idempotency_key SET transfer_id = ? WHERE user_id = ? AND idem_key = ?",
                transferId, userId, idemKey
        );
    }

    private void insertPendingVerifyTransfer(
            String transferId,
            String userId,
            UUID idemKey,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            Instant createdAt,
            Instant nextCheckAt
    ) {
        paymentJdbc.update("""
                INSERT INTO idempotency_key (user_id, idem_key, request_hash, status, response_code, created_at, updated_at)
                VALUES (?, ?, ?, 'COMPLETED', 202, ?, ?)
                """,
                userId, idemKey, "hash-" + transferId, Timestamp.from(createdAt), Timestamp.from(createdAt)
        );
        paymentJdbc.update("""
                INSERT INTO transfer (
                    id, user_id, idem_key, from_account, to_account, amount, fee, currency,
                    description, status, check_attempts, next_check_at, version, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, 0.00, 'VND', 'Pending verify test', 'PENDING_VERIFY', 0, ?, 1, ?, ?)
                """,
                transferId, userId, idemKey, fromAccount, toAccount, amount,
                Timestamp.from(nextCheckAt), Timestamp.from(createdAt), Timestamp.from(createdAt)
        );
        paymentJdbc.update(
                "UPDATE idempotency_key SET transfer_id = ? WHERE user_id = ? AND idem_key = ?",
                transferId, userId, idemKey
        );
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

    private HttpResponse<String> postReconcilerRunOnce(String operatorId) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + paymentPort + "/api/v1/reconciler/run-once"))
                .header("X-Operator-Id", operatorId)
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postManualResolve(
            String transferId,
            String operatorId,
            String resolution,
            String coreTxnId,
            String reason
    ) throws Exception {
        String coreTxnJson = coreTxnId != null ? "\"" + coreTxnId + "\"" : "null";
        String payload = """
                {
                  "resolution": "%s",
                  "coreTxnId": %s,
                  "reason": "%s"
                }
                """.formatted(resolution, coreTxnJson, reason);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + paymentPort + "/api/v1/transfers/" + transferId + "/manual-resolve"))
                .header("Content-Type", "application/json")
                .header("X-Operator-Id", operatorId)
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postCreateApproval(
            String makerId,
            String fromAccount,
            String toAccount,
            BigDecimal amount,
            String description,
            boolean submitImmediately
    ) throws Exception {
        String payload = """
                {
                  "fromAccount": "%s",
                  "toAccount": "%s",
                  "amount": %s,
                  "currency": "VND",
                  "description": "%s",
                  "submitImmediately": %s
                }
                """.formatted(fromAccount, toAccount, amount.toPlainString(), description, submitImmediately);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + paymentPort + "/api/v1/approvals"))
                .header("Content-Type", "application/json")
                .header("X-User-Id", makerId)
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> putUpdateApproval(
            String approvalId,
            String makerId,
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
                .uri(URI.create("http://127.0.0.1:" + paymentPort + "/api/v1/approvals/" + approvalId))
                .header("Content-Type", "application/json")
                .header("X-User-Id", makerId)
                .timeout(Duration.ofSeconds(10))
                .PUT(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postApprovalAction(
            String approvalId,
            String action,
            String userId,
            String reason
    ) throws Exception {
        String body = reason != null ? """
                {"reason": "%s"}
                """.formatted(reason) : "{}";
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + paymentPort + "/api/v1/approvals/" + approvalId + "/" + action))
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + paymentPort + path))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }
}
