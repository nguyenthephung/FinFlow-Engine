package io.finflow.payment.application;

import io.finflow.payment.config.FinflowProperties;
import io.finflow.payment.domain.ApprovalRequiredException;
import io.finflow.payment.domain.CoreBusinessRejectedException;
import io.finflow.payment.domain.CoreTimeoutException;
import io.finflow.payment.domain.CoreUnavailableException;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.AccountLockManager;
import io.finflow.payment.infrastructure.CoreBankingClient;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TransferOrchestrationServiceTest {

    private AccountLockManager lockManager;
    private TransferTxService txService;
    private CoreBankingClient coreClient;
    private TransferOrchestrationService service;

    @BeforeEach
    void setUp() {
        lockManager = mock(AccountLockManager.class);
        txService = mock(TransferTxService.class);
        coreClient = mock(CoreBankingClient.class);
        when(lockManager.acquire(any())).thenReturn(AccountLockManager.LockHandle.NO_OP);
        FinflowProperties props = new FinflowProperties(
                new FinflowProperties.CoreProperties("http://localhost:8082", 1000, 3000),
                new FinflowProperties.RedisProperties(false, "redis://localhost:6379", 2, 15),
                new FinflowProperties.ResilienceProperties(
                        new FinflowProperties.BulkheadProperties(20, 0),
                        new FinflowProperties.CircuitBreakerProperties(10, 5, 50f, 10, 3)
                ),
                new FinflowProperties.ReconcilerProperties(
                        true, 3000, 20, 30, 5, 15, List.of(5L),
                        new FinflowProperties.InquiryRetryProperties(3, 10, 2.0, 0.5)
                ),
                new FinflowProperties.MakerCheckerProperties(true, new BigDecimal("50000000.00"))
        );
        service = new TransferOrchestrationService(
                lockManager, txService, coreClient, props, new ObjectMapper(), new SimpleMeterRegistry()
        );
    }

    @Test
    void execute_coreTimeout_marksPendingVerifyAndReturns202() {
        InitiateTransferCommand cmd = sampleCommand();
        Transfer transfer = sampleTransfer(cmd);
        when(txService.beginTransfer(eq(cmd), any())).thenReturn(Tx1Result.started(transfer));
        when(coreClient.postTransfer(any(), any(), any(), any(), any(), any()))
                .thenThrow(new CoreTimeoutException("read timed out", null));

        TransferExecutionOutcome outcome = service.execute(cmd);

        assertThat(outcome.httpStatus()).isEqualTo(202);
        assertThat(outcome.idempotentReplayed()).isFalse();
        assertThat(outcome.responseBodyJson()).contains("PENDING_VERIFY");

        ArgumentCaptor<TransferFinalization> captor = ArgumentCaptor.forClass(TransferFinalization.class);
        verify(txService).finalizeTransfer(eq(transfer), captor.capture());
        assertThat(captor.getValue().targetStatus()).isEqualTo(TransferStatus.PENDING_VERIFY);
        assertThat(captor.getValue().nextCheckAt()).isNotNull();
    }

    @Test
    void execute_circuitOpenOrBulkheadFull_marksFailedAndReturns503WithRetryAfter() {
        InitiateTransferCommand cmd = sampleCommand();
        Transfer transfer = sampleTransfer(cmd);
        when(txService.beginTransfer(eq(cmd), any())).thenReturn(Tx1Result.started(transfer));

        CircuitBreaker cb = CircuitBreaker.ofDefaults("coreTransfer");
        when(coreClient.postTransfer(any(), any(), any(), any(), any(), any()))
                .thenThrow(CallNotPermittedException.createCallNotPermittedException(cb));

        TransferExecutionOutcome cbOutcome = service.execute(cmd);
        assertThat(cbOutcome.httpStatus()).isEqualTo(503);
        assertThat(cbOutcome.retryAfterSeconds()).isEqualTo(10);
        assertThat(cbOutcome.responseBodyJson()).contains("CORE_CIRCUIT_OPEN");

        Bulkhead bh = Bulkhead.ofDefaults("coreTransfer");
        doThrow(BulkheadFullException.createBulkheadFullException(bh))
                .when(coreClient).postTransfer(any(), any(), any(), any(), any(), any());

        TransferExecutionOutcome bhOutcome = service.execute(cmd);
        assertThat(bhOutcome.httpStatus()).isEqualTo(503);
        assertThat(bhOutcome.retryAfterSeconds()).isEqualTo(5);
        assertThat(bhOutcome.responseBodyJson()).contains("CORE_BULKHEAD_FULL");
    }

    @Test
    void execute_coreBusinessRejectedOrUnavailable_mapsToExpectedHttpStatus() {
        InitiateTransferCommand cmd = sampleCommand();
        Transfer transfer = sampleTransfer(cmd);
        when(txService.beginTransfer(eq(cmd), any())).thenReturn(Tx1Result.started(transfer));

        when(coreClient.postTransfer(any(), any(), any(), any(), any(), any()))
                .thenThrow(new CoreBusinessRejectedException("INSUFFICIENT_FUNDS", "Insufficient funds"));
        TransferExecutionOutcome rejected = service.execute(cmd);
        assertThat(rejected.httpStatus()).isEqualTo(422);
        assertThat(rejected.responseBodyJson()).contains("INSUFFICIENT_FUNDS");

        doThrow(new CoreUnavailableException("Core 503", null))
                .when(coreClient).postTransfer(any(), any(), any(), any(), any(), any());
        TransferExecutionOutcome unavailable = service.execute(cmd);
        assertThat(unavailable.httpStatus()).isEqualTo(503);
        assertThat(unavailable.retryAfterSeconds()).isEqualTo(10);
        assertThat(unavailable.responseBodyJson()).contains("CORE_UNAVAILABLE");
    }

    @Test
    void execute_idempotentReplay_skipsCoreCallAndTx2() {
        InitiateTransferCommand cmd = sampleCommand();
        when(txService.beginTransfer(eq(cmd), any()))
                .thenReturn(Tx1Result.replayed(200, "{\"status\":\"SUCCESS\"}"));

        TransferExecutionOutcome outcome = service.execute(cmd);

        assertThat(outcome.httpStatus()).isEqualTo(200);
        assertThat(outcome.idempotentReplayed()).isTrue();
        verify(coreClient, never()).postTransfer(any(), any(), any(), any(), any(), any());
        verify(txService, never()).finalizeTransfer(any(), any());
    }

    @Test
    void execute_above50MillionThreshold_throwsApprovalRequiredWithoutCallingTx1() {
        InitiateTransferCommand highValue = new InitiateTransferCommand(
                "user-001", UUID.randomUUID(), "1000000001", "1000000002",
                new BigDecimal("50000000.01"), "VND", "over threshold"
        );

        assertThatThrownBy(() -> service.execute(highValue))
                .isInstanceOf(ApprovalRequiredException.class);

        verify(txService, never()).beginTransfer(any(), any());
        verify(coreClient, never()).postTransfer(any(), any(), any(), any(), any(), any());
    }

    @Test
    void executeApprovedTransfer_above50MillionThreshold_bypassesGateAndExecutesPhase1() {
        InitiateTransferCommand highValue = new InitiateTransferCommand(
                "maker-01", UUID.randomUUID(), "1000000001", "1000000002",
                new BigDecimal("75000000.00"), "VND", "approved transfer"
        );
        Transfer transfer = sampleTransfer(highValue);
        when(txService.beginTransfer(eq(highValue), any())).thenReturn(Tx1Result.started(transfer));
        when(coreClient.postTransfer(any(), any(), any(), any(), any(), any()))
                .thenReturn(new CoreBankingClient.CorePostResponse(
                        "CORE-75M", transfer.getId(), "1000000001", "1000000002",
                        highValue.amount(), "VND", "POSTED", Instant.now(), false
                ));

        TransferExecutionOutcome outcome = service.executeApprovedTransfer(highValue);

        assertThat(outcome.httpStatus()).isEqualTo(200);
        assertThat(outcome.transferId()).isEqualTo(transfer.getId());
        assertThat(outcome.responseBodyJson()).contains("CORE-75M");
    }

    private InitiateTransferCommand sampleCommand() {
        return new InitiateTransferCommand(
                "user-001",
                UUID.randomUUID(),
                "1000000001",
                "1000000002",
                new BigDecimal("1000000.00"),
                "VND",
                "unit test"
        );
    }

    private Transfer sampleTransfer(InitiateTransferCommand cmd) {
        Instant now = Instant.now();
        return Transfer.initiateProcessing(
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                cmd.userId(),
                cmd.idempotencyKey(),
                cmd.fromAccount(),
                cmd.toAccount(),
                cmd.amount(),
                new BigDecimal("0.00"),
                cmd.currency(),
                cmd.description(),
                now,
                now.plusSeconds(30)
        );
    }
}
