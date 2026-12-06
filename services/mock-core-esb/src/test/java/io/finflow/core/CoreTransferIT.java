package io.finflow.core;

import com.github.f4b6a3.ulid.UlidCreator;
import io.finflow.core.application.ChaosService;
import io.finflow.core.application.CoreTransferCommand;
import io.finflow.core.application.CoreTransferResult;
import io.finflow.core.application.CoreTransferService;
import io.finflow.core.domain.ChaosMode;
import io.finflow.core.domain.CoreInsufficientFundsException;
import io.finflow.core.infrastructure.CoreAccountRepository;
import io.finflow.core.infrastructure.CoreLedgerEntryRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CoreTransferIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    CoreTransferService transferService;

    @Autowired
    ChaosService chaosService;

    @Autowired
    CoreAccountRepository accountRepository;

    @Autowired
    CoreLedgerEntryRepository ledgerRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @AfterEach
    void resetChaos() {
        chaosService.reset();
    }

    @Test
    void getAccounts_afterFlywaySeed_returnsSixSeededAccounts() throws Exception {
        mvc.perform(get("/core/accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$[0].accountNo").value("1000000001"))
                .andExpect(jsonPath("$[5].accountNo").value("1000000099"))
                .andExpect(jsonPath("$[5].status").value("FROZEN"));

        mvc.perform(get("/core/accounts/1000000001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerName").value("Nguyen Van A"))
                .andExpect(jsonPath("$.currency").value("VND"));

        mvc.perform(get("/core/accounts/9999999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CORE_ACCOUNT_NOT_FOUND"));
    }

    @Test
    void postTransfer_validRequest_debitsCreditsAndSupportsInquiry() throws Exception {
        BigDecimal fromBefore = balanceOf("1000000001");
        BigDecimal toBefore = balanceOf("1000000002");
        BigDecimal amount = new BigDecimal("1500000.00");
        String externalRef = UlidCreator.getMonotonicUlid().toString();

        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", externalRef)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fromAccount": "1000000001",
                                  "toAccount": "1000000002",
                                  "amount": 1500000.00,
                                  "currency": "VND",
                                  "description": "Internal transfer test"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalRef").value(externalRef))
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andExpect(jsonPath("$.coreTxnId").isNotEmpty());

        assertThat(balanceOf("1000000001")).isEqualByComparingTo(fromBefore.subtract(amount));
        assertThat(balanceOf("1000000002")).isEqualByComparingTo(toBefore.add(amount));

        mvc.perform(get("/core/transfers").param("ref", externalRef))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalRef").value(externalRef))
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.idempotentReplay").doesNotExist());
    }

    @Test
    void postTransfer_duplicateExternalRef_replaysSamePayloadOrRejectsConflict422() throws Exception {
        BigDecimal fromBefore = balanceOf("1000000001");
        BigDecimal amount = new BigDecimal("250000.00");
        String externalRef = UlidCreator.getMonotonicUlid().toString();
        String payload = """
                {
                  "fromAccount": "1000000001",
                  "toAccount": "1000000002",
                  "amount": 250000.00,
                  "currency": "VND"
                }
                """;

        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", externalRef)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false));

        // Same externalRef + same payload -> 200 OK idempotent replay, no extra debit
        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", externalRef)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(true));

        assertThat(balanceOf("1000000001")).isEqualByComparingTo(fromBefore.subtract(amount));

        // Same externalRef + different amount -> 422 CORE_EXTERNAL_REF_CONFLICT
        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", externalRef)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fromAccount": "1000000001",
                                  "toAccount": "1000000002",
                                  "amount": 300000.00,
                                  "currency": "VND"
                                }
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CORE_EXTERNAL_REF_CONFLICT"));
    }

    @Test
    void postTransfer_businessAndValidationErrors_returnExpectedProblemDetails() throws Exception {
        String ref1 = UlidCreator.getMonotonicUlid().toString();

        // Missing X-External-Ref -> 400
        mvc.perform(post("/core/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccount":"1000000001","toAccount":"1000000002","amount":1000.00,"currency":"VND"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Same account -> 400
        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", ref1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccount":"1000000001","toAccount":"1000000001","amount":1000.00,"currency":"VND"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Frozen account -> 422 CORE_ACCOUNT_INACTIVE
        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", UlidCreator.getMonotonicUlid().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccount":"1000000099","toAccount":"1000000001","amount":1000.00,"currency":"VND"}
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CORE_ACCOUNT_INACTIVE"));

        // Unknown account -> 404 CORE_ACCOUNT_NOT_FOUND
        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", UlidCreator.getMonotonicUlid().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccount":"9999999999","toAccount":"1000000001","amount":1000.00,"currency":"VND"}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CORE_ACCOUNT_NOT_FOUND"));

        // Insufficient funds -> 422 CORE_INSUFFICIENT_FUNDS
        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", UlidCreator.getMonotonicUlid().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccount":"1000000005","toAccount":"1000000001","amount":999999999.00,"currency":"VND"}
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CORE_INSUFFICIENT_FUNDS"));
    }

    @Test
    void chaosControl_coreDownAndTimeoutAfterDebit_behaveAsSpecified() throws Exception {
        BigDecimal fromBefore = balanceOf("1000000003");
        String downRef = UlidCreator.getMonotonicUlid().toString();

        // Enable CORE_DOWN
        mvc.perform(post("/chaos/config")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mode": "CORE_DOWN", "delayMs": 0}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("CORE_DOWN"))
                .andExpect(jsonPath("$.delayMs").value(0));

        // POST and GET both return 503 and DB is untouched
        mvc.perform(post("/core/transfers")
                        .header("X-External-Ref", downRef)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccount":"1000000003","toAccount":"1000000004","amount":100000.00,"currency":"VND"}
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CORE_SYSTEM_UNAVAILABLE"));

        mvc.perform(get("/core/transfers").param("ref", downRef))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CORE_SYSTEM_UNAVAILABLE"));

        assertThat(balanceOf("1000000003")).isEqualByComparingTo(fromBefore);
        assertThat(ledgerRepository.findByExternalRef(downRef)).isEmpty();

        // Enable TIMEOUT_AFTER_DEBIT (400ms delay after DB commit)
        mvc.perform(post("/chaos/config")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mode": "TIMEOUT_AFTER_DEBIT", "delayMs": 400}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("TIMEOUT_AFTER_DEBIT"))
                .andExpect(jsonPath("$.delayMs").value(400));

        String timeoutRef = UlidCreator.getMonotonicUlid().toString();
        long startNanos = System.nanoTime();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<CoreTransferResult> postFuture = executor.submit(() -> transferService.executeTransfer(
                    new CoreTransferCommand(timeoutRef, "1000000003", "1000000004", new BigDecimal("100000.00"), "VND", "chaos test")
            ));

            // Poll GET /core/transfers?ref=... BEFORE the 400ms post-commit sleep finishes
            boolean visibleBeforeResponse = false;
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(350);
            while (System.nanoTime() < deadline) {
                if (ledgerRepository.findByExternalRef(timeoutRef).isPresent()) {
                    visibleBeforeResponse = true;
                    break;
                }
                Thread.sleep(20);
            }

            assertThat(visibleBeforeResponse)
                    .as("Ledger entry must be COMMITTED before TIMEOUT_AFTER_DEBIT sleep finishes")
                    .isTrue();

            // Inquiry endpoint must succeed immediately even while TIMEOUT_AFTER_DEBIT is active
            mvc.perform(get("/core/transfers").param("ref", timeoutRef))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("POSTED"));

            CoreTransferResult result = postFuture.get(5, TimeUnit.SECONDS);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            assertThat(result.externalRef()).isEqualTo(timeoutRef);
            assertThat(elapsedMs).isGreaterThanOrEqualTo(350L);
        }
    }

    @Test
    void coreTransfer_20ParallelSameExternalRef_debitedExactlyOnce() throws Exception {
        BigDecimal fromBefore = balanceOf("1000000001");
        BigDecimal toBefore = balanceOf("1000000002");
        BigDecimal amount = new BigDecimal("500000.00");
        String sharedExternalRef = UlidCreator.getMonotonicUlid().toString();
        int threads = 20;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CoreTransferResult>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return transferService.executeTransfer(new CoreTransferCommand(
                            sharedExternalRef, "1000000001", "1000000002", amount, "VND", "concurrent duplicate"
                    ));
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<CoreTransferResult> results = new ArrayList<>();
            for (Future<CoreTransferResult> f : futures) {
                results.add(f.get(10, TimeUnit.SECONDS));
            }

            assertThat(results).hasSize(threads);
            String coreTxnId = results.getFirst().coreTxnId();
            assertThat(results).allSatisfy(r -> assertThat(r.coreTxnId()).isEqualTo(coreTxnId));
            assertThat(results.stream().filter(r -> !r.idempotentReplay()).count()).isEqualTo(1);
        }

        assertThat(balanceOf("1000000001")).isEqualByComparingTo(fromBefore.subtract(amount));
        assertThat(balanceOf("1000000002")).isEqualByComparingTo(toBefore.add(amount));
        Integer ledgerCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core_ledger_entry WHERE external_ref = ?",
                Integer.class,
                sharedExternalRef
        );
        assertThat(ledgerCount).isEqualTo(1);
    }

    @Test
    void coreTransfer_parallelReverseTransfers_zeroDeadlocksAndSumInvariant() throws Exception {
        BigDecimal balanceA = balanceOf("1000000003");
        BigDecimal balanceB = balanceOf("1000000004");
        BigDecimal initialSum = balanceA.add(balanceB);
        BigDecimal amount = new BigDecimal("100000.00");
        int perDirection = 20;

        CountDownLatch ready = new CountDownLatch(perDirection * 2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CoreTransferResult>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < perDirection; i++) {
                String refAB = UlidCreator.getMonotonicUlid().toString();
                String refBA = UlidCreator.getMonotonicUlid().toString();
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return transferService.executeTransfer(new CoreTransferCommand(
                            refAB, "1000000003", "1000000004", amount, "VND", "A->B"
                    ));
                }));
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return transferService.executeTransfer(new CoreTransferCommand(
                            refBA, "1000000004", "1000000003", amount, "VND", "B->A"
                    ));
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<CoreTransferResult> f : futures) {
                CoreTransferResult result = f.get(15, TimeUnit.SECONDS);
                assertThat(result.coreTxnId()).startsWith("CORE-");
            }
        }

        BigDecimal finalA = balanceOf("1000000003");
        BigDecimal finalB = balanceOf("1000000004");
        assertThat(finalA).isEqualByComparingTo(balanceA);
        assertThat(finalB).isEqualByComparingTo(balanceB);
        assertThat(finalA.add(finalB)).isEqualByComparingTo(initialSum);
    }

    @Test
    void coreTransfer_20ParallelDebitsExceedingBalance_neverNegativeBalance() throws Exception {
        // Set 1000000005 to exactly 10,000,000.00 for this invariant test
        jdbcTemplate.update("UPDATE core_account SET balance = 10000000.00 WHERE account_no = '1000000005'");
        BigDecimal initialBalance = balanceOf("1000000005");
        BigDecimal amount = new BigDecimal("1000000.00");
        int threads = 20;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                String ref = UlidCreator.getMonotonicUlid().toString();
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        transferService.executeTransfer(new CoreTransferCommand(
                                ref, "1000000005", "1000000001", amount, "VND", "race debit"
                        ));
                        return true;
                    } catch (CoreInsufficientFundsException ex) {
                        return false;
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            long succeeded = 0;
            for (Future<Boolean> f : futures) {
                if (f.get(15, TimeUnit.SECONDS)) {
                    succeeded++;
                }
            }

            BigDecimal finalBalance = balanceOf("1000000005");
            assertThat(succeeded).isEqualTo(10);
            assertThat(finalBalance).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(initialBalance.subtract(finalBalance))
                    .isEqualByComparingTo(amount.multiply(BigDecimal.valueOf(succeeded)));
        }
    }

    private BigDecimal balanceOf(String accountNo) {
        return accountRepository.findById(accountNo).orElseThrow().getBalance();
    }
}
