package io.finflow.payment.application;

import io.finflow.payment.config.FinflowProperties;
import io.finflow.payment.domain.CoreTimeoutException;
import io.finflow.payment.domain.CoreTxnNotFoundException;
import io.finflow.payment.domain.CoreUnavailableException;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.CoreBankingClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReconcilerServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-06T05:00:00Z");

    private ReconcilerTxService txService;
    private CoreBankingClient coreClient;
    private SimpleMeterRegistry meterRegistry;
    private ReconcilerService reconcilerService;

    @BeforeEach
    void setUp() {
        txService = mock(ReconcilerTxService.class);
        coreClient = mock(CoreBankingClient.class);
        meterRegistry = new SimpleMeterRegistry();
        FinflowProperties props = new FinflowProperties(
                new FinflowProperties.CoreProperties("http://localhost:8082", 1000, 3000),
                new FinflowProperties.RedisProperties(false, "redis://localhost:6379", 2, 15),
                new FinflowProperties.ResilienceProperties(
                        new FinflowProperties.BulkheadProperties(20, 0),
                        new FinflowProperties.CircuitBreakerProperties(10, 5, 50f, 10, 3)
                ),
                new FinflowProperties.ReconcilerProperties(
                        true,
                        3000,
                        20,
                        30,
                        5,
                        15,
                        List.of(5L, 15L, 30L, 60L, 120L),
                        new FinflowProperties.InquiryRetryProperties(3, 10, 2.0, 0.5)
                ),
                new FinflowProperties.MakerCheckerProperties(true, new BigDecimal("50000000.00"))
        );
        reconcilerService = new ReconcilerService(
                txService, coreClient, props, meterRegistry, Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void runOnce_coreReturnsPosted_resolvesPendingVerifyToSuccess() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 0, FIXED_NOW.minusSeconds(30));
        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(transfer));
        when(coreClient.inquireTransfer(transfer.getId())).thenReturn(new CoreBankingClient.CoreInquiryResponse(
                "CORE-123", transfer.getId(), "1000000001", "1000000002",
                new BigDecimal("1000000.00"), "VND", "POSTED", FIXED_NOW
        ));
        when(txService.applyReconciliationOutcome(eq(transfer), any())).thenReturn(ReconciliationOutcome.SUCCESS);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(1, 1, 0, 0, 0, 0));
        ArgumentCaptor<ReconciliationDecision> captor = ArgumentCaptor.forClass(ReconciliationDecision.class);
        verify(txService).applyReconciliationOutcome(eq(transfer), captor.capture());
        assertThat(captor.getValue().targetStatus()).isEqualTo(TransferStatus.SUCCESS);
        assertThat(captor.getValue().coreTxnId()).isEqualTo("CORE-123");
        assertThat(captor.getValue().newCheckAttempts()).isEqualTo(1);
        assertThat(captor.getValue().nextCheckAt()).isNull();
    }

    @Test
    void runOnce_coreReturnsReversed_resolvesToFailedWithCoreTxnReversed() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 1, FIXED_NOW.minusSeconds(60));
        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(transfer));
        when(coreClient.inquireTransfer(transfer.getId())).thenReturn(new CoreBankingClient.CoreInquiryResponse(
                "CORE-REV", transfer.getId(), "1000000001", "1000000002",
                new BigDecimal("1000000.00"), "VND", "REVERSED", FIXED_NOW
        ));
        when(txService.applyReconciliationOutcome(eq(transfer), any())).thenReturn(ReconciliationOutcome.FAILED);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(1, 0, 1, 0, 0, 0));
        ArgumentCaptor<ReconciliationDecision> captor = ArgumentCaptor.forClass(ReconciliationDecision.class);
        verify(txService).applyReconciliationOutcome(eq(transfer), captor.capture());
        assertThat(captor.getValue().targetStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(captor.getValue().failCode()).isEqualTo("CORE_TXN_REVERSED");
    }

    @Test
    void runOnce_coreReturns404WithinGraceWindow_reschedulesInsteadOfFailing() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 0, FIXED_NOW.minusSeconds(5));
        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(transfer));
        when(coreClient.inquireTransfer(transfer.getId()))
                .thenThrow(new CoreTxnNotFoundException(transfer.getId()));
        when(txService.applyReconciliationOutcome(eq(transfer), any())).thenReturn(ReconciliationOutcome.RESCHEDULED);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(1, 0, 0, 1, 0, 0));
        ArgumentCaptor<ReconciliationDecision> captor = ArgumentCaptor.forClass(ReconciliationDecision.class);
        verify(txService).applyReconciliationOutcome(eq(transfer), captor.capture());
        assertThat(captor.getValue().targetStatus()).isEqualTo(TransferStatus.PENDING_VERIFY);
        assertThat(captor.getValue().newCheckAttempts()).isEqualTo(1);
        assertThat(captor.getValue().nextCheckAt()).isEqualTo(FIXED_NOW.plusSeconds(5));
    }

    @Test
    void runOnce_coreReturns404AfterGraceWindow_marksFailedWithProperFailCode() {
        Transfer pending = transferInState(TransferStatus.PENDING_VERIFY, 0, FIXED_NOW.minusSeconds(20));
        Transfer processing = transferInState(TransferStatus.PROCESSING, 0, FIXED_NOW.minusSeconds(40));
        ReflectionTestUtils.setField(processing, "id", "01JEX5K9Q1A2B3C4D5E6F7G8H0");

        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(pending, processing));
        when(coreClient.inquireTransfer(pending.getId())).thenThrow(new CoreTxnNotFoundException(pending.getId()));
        when(coreClient.inquireTransfer(processing.getId())).thenThrow(new CoreTxnNotFoundException(processing.getId()));
        when(txService.applyReconciliationOutcome(any(), any())).thenReturn(ReconciliationOutcome.FAILED);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(2, 0, 2, 0, 0, 0));

        ArgumentCaptor<ReconciliationDecision> pendingDecision = ArgumentCaptor.forClass(ReconciliationDecision.class);
        verify(txService).applyReconciliationOutcome(eq(pending), pendingDecision.capture());
        assertThat(pendingDecision.getValue().targetStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(pendingDecision.getValue().failCode()).isEqualTo("CORE_TXN_NOT_FOUND");

        ArgumentCaptor<ReconciliationDecision> procDecision = ArgumentCaptor.forClass(ReconciliationDecision.class);
        verify(txService).applyReconciliationOutcome(eq(processing), procDecision.capture());
        assertThat(procDecision.getValue().targetStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(procDecision.getValue().failCode()).isEqualTo("CRASH_RECOVERY_NOT_FOUND");
    }

    @Test
    void runOnce_coreUnavailableBelowMaxAttempts_reschedulesWithBackoff() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 2, FIXED_NOW.minusSeconds(60));
        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(transfer));
        when(coreClient.inquireTransfer(transfer.getId()))
                .thenThrow(new CoreUnavailableException("503 Service Unavailable", null));
        when(txService.applyReconciliationOutcome(eq(transfer), any())).thenReturn(ReconciliationOutcome.RESCHEDULED);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(1, 0, 0, 1, 0, 0));
        ArgumentCaptor<ReconciliationDecision> captor = ArgumentCaptor.forClass(ReconciliationDecision.class);
        verify(txService).applyReconciliationOutcome(eq(transfer), captor.capture());
        assertThat(captor.getValue().targetStatus()).isEqualTo(TransferStatus.PENDING_VERIFY);
        assertThat(captor.getValue().newCheckAttempts()).isEqualTo(3);
        // 3rd attempt -> index 2 -> 30s backoff
        assertThat(captor.getValue().nextCheckAt()).isEqualTo(FIXED_NOW.plusSeconds(30));
    }

    @Test
    void runOnce_coreTimeoutReachesMaxAttempts_escalatesPendingVerifyToManualReview() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 4, FIXED_NOW.minusSeconds(300));
        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(transfer));
        when(coreClient.inquireTransfer(transfer.getId()))
                .thenThrow(new CoreTimeoutException("read timed out", null));
        when(txService.applyReconciliationOutcome(eq(transfer), any())).thenReturn(ReconciliationOutcome.MANUAL_REVIEW);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(1, 0, 0, 0, 1, 0));
        ArgumentCaptor<ReconciliationDecision> captor = ArgumentCaptor.forClass(ReconciliationDecision.class);
        verify(txService).applyReconciliationOutcome(eq(transfer), captor.capture());
        assertThat(captor.getValue().targetStatus()).isEqualTo(TransferStatus.MANUAL_REVIEW);
        assertThat(captor.getValue().failCode()).isEqualTo("RECON_MAX_ATTEMPTS_EXCEEDED");
        assertThat(captor.getValue().newCheckAttempts()).isEqualTo(5);
        assertThat(captor.getValue().nextCheckAt()).isNull();
    }

    @Test
    void runOnce_coreUnavailableOnStaleProcessingAtMaxAttempts_transitionsToPendingVerifyFirst() {
        Transfer transfer = transferInState(TransferStatus.PROCESSING, 4, FIXED_NOW.minusSeconds(300));
        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(transfer));
        when(coreClient.inquireTransfer(transfer.getId()))
                .thenThrow(new CoreUnavailableException("503", null));
        when(txService.applyReconciliationOutcome(eq(transfer), any())).thenReturn(ReconciliationOutcome.RESCHEDULED);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(1, 0, 0, 1, 0, 0));
        ArgumentCaptor<ReconciliationDecision> captor = ArgumentCaptor.forClass(ReconciliationDecision.class);
        verify(txService).applyReconciliationOutcome(eq(transfer), captor.capture());
        // PROCESSING cannot jump directly to MANUAL_REVIEW; transitions to PENDING_VERIFY first
        assertThat(captor.getValue().targetStatus()).isEqualTo(TransferStatus.PENDING_VERIFY);
        assertThat(captor.getValue().nextCheckAt()).isEqualTo(FIXED_NOW.plusSeconds(120));
    }

    @Test
    void runOnce_concurrentUpdateSkipped_talliesSkippedConcurrent() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 0, FIXED_NOW.minusSeconds(30));
        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(transfer));
        when(coreClient.inquireTransfer(transfer.getId())).thenReturn(new CoreBankingClient.CoreInquiryResponse(
                "CORE-123", transfer.getId(), "1000000001", "1000000002",
                new BigDecimal("1000000.00"), "VND", "POSTED", FIXED_NOW
        ));
        when(txService.applyReconciliationOutcome(eq(transfer), any()))
                .thenReturn(ReconciliationOutcome.SKIPPED_CONCURRENT);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(1, 0, 0, 0, 0, 1));
    }

    @Test
    void runOnce_unexpectedExceptionOnFirstItem_continuesProcessingRemainingBatch() {
        Transfer failing = transferInState(TransferStatus.PENDING_VERIFY, 0, FIXED_NOW.minusSeconds(30));
        Transfer healthy = transferInState(TransferStatus.PENDING_VERIFY, 0, FIXED_NOW.minusSeconds(30));
        ReflectionTestUtils.setField(healthy, "id", "01JEX5K9Q1A2B3C4D5E6F7G8H0");

        when(txService.claimDueTransfers(20, 30)).thenReturn(List.of(failing, healthy));
        when(coreClient.inquireTransfer(failing.getId())).thenThrow(new IllegalStateException("unexpected boom"));
        when(coreClient.inquireTransfer(healthy.getId())).thenReturn(new CoreBankingClient.CoreInquiryResponse(
                "CORE-OK", healthy.getId(), "1000000001", "1000000002",
                new BigDecimal("1000000.00"), "VND", "POSTED", FIXED_NOW
        ));
        when(txService.applyReconciliationOutcome(eq(healthy), any())).thenReturn(ReconciliationOutcome.SUCCESS);

        ReconcilerRunSummary summary = reconcilerService.runOnce();

        assertThat(summary).isEqualTo(new ReconcilerRunSummary(2, 1, 0, 0, 0, 0));
    }

    private Transfer transferInState(TransferStatus status, int checkAttempts, Instant createdAt) {
        Transfer t = Transfer.initiateProcessing(
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "user-001",
                UUID.randomUUID(),
                "1000000001",
                "1000000002",
                new BigDecimal("1000000.00"),
                new BigDecimal("0.00"),
                "VND",
                "reconciler test",
                createdAt,
                createdAt.plusSeconds(5)
        );
        ReflectionTestUtils.setField(t, "status", status);
        ReflectionTestUtils.setField(t, "checkAttempts", checkAttempts);
        ReflectionTestUtils.setField(t, "version", 2L);
        return t;
    }
}
