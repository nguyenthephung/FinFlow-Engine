package io.finflow.payment.application;

import io.finflow.payment.domain.IllegalStateTransitionException;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.IdempotencyKeyRepository;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReconcilerTxServiceTest {

    private TransferRepository transferRepository;
    private IdempotencyKeyRepository idempotencyKeyRepository;
    private OutboxEventRepository outboxEventRepository;
    private ReconcilerTxService txService;

    @BeforeEach
    void setUp() {
        transferRepository = mock(TransferRepository.class);
        idempotencyKeyRepository = mock(IdempotencyKeyRepository.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        txService = new ReconcilerTxService(
                transferRepository, idempotencyKeyRepository, outboxEventRepository, new ObjectMapper()
        );
    }

    @Test
    void applyReconciliationOutcome_pendingVerifyToSuccess_syncsIdempotencyKey200AndWritesOutbox() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 2L);
        ReconciliationDecision decision = new ReconciliationDecision(
                TransferStatus.SUCCESS, "CORE-999", null, 1, null, ReconciliationOutcome.SUCCESS, null
        );
        when(transferRepository.reconcileTransition(
                transfer.getId(), "PENDING_VERIFY", 2L, "SUCCESS", "CORE-999", null, 1, null
        )).thenReturn(1);

        ReconciliationOutcome outcome = txService.applyReconciliationOutcome(transfer, decision);

        assertThat(outcome).isEqualTo(ReconciliationOutcome.SUCCESS);
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(idempotencyKeyRepository).markCompleted(
                eq(transfer.getUserId()), eq(transfer.getIdemKey()), eq(200), bodyCaptor.capture()
        );
        assertThat(bodyCaptor.getValue()).contains("\"SUCCESS\"").contains("CORE-999");

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository, times(2)).save(captor.capture());
        List<OutboxEvent> events = captor.getAllValues();
        assertThat(events.get(0).getTopic()).isEqualTo("transfer.events");
        assertThat(events.get(0).getEventType()).isEqualTo("TRANSFER_COMPLETED");
        assertThat(events.get(0).getPayload()).contains("****0001").doesNotContain("1000000001");
        assertThat(events.get(1).getTopic()).isEqualTo("audit.events");
        assertThat(events.get(1).getPayload()).contains("SYSTEM_RECONCILER").contains("TRANSFER_RECONCILED");
    }

    @Test
    void applyReconciliationOutcome_staleProcessingToSuccess_syncsIdempotencyKey200AndWritesOutbox() {
        Transfer transfer = transferInState(TransferStatus.PROCESSING, 1L);
        ReconciliationDecision decision = new ReconciliationDecision(
                TransferStatus.SUCCESS, "CORE-100", null, 1, null, ReconciliationOutcome.SUCCESS, null
        );
        when(transferRepository.reconcileTransition(
                transfer.getId(), "PROCESSING", 1L, "SUCCESS", "CORE-100", null, 1, null
        )).thenReturn(1);

        ReconciliationOutcome outcome = txService.applyReconciliationOutcome(transfer, decision);

        assertThat(outcome).isEqualTo(ReconciliationOutcome.SUCCESS);
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(idempotencyKeyRepository).markCompleted(
                eq(transfer.getUserId()), eq(transfer.getIdemKey()), eq(200), bodyCaptor.capture()
        );
        assertThat(bodyCaptor.getValue()).contains("\"SUCCESS\"").contains("CORE-100");
        verify(outboxEventRepository, times(2)).save(any());
    }

    @Test
    void applyReconciliationOutcome_staleProcessingToFailed_syncsIdempotencyKey503AndWritesOutbox() {
        Transfer transfer = transferInState(TransferStatus.PROCESSING, 1L);
        ReconciliationDecision decision = new ReconciliationDecision(
                TransferStatus.FAILED, null, "CRASH_RECOVERY_NOT_FOUND", 1, null, ReconciliationOutcome.FAILED, null
        );
        when(transferRepository.reconcileTransition(
                transfer.getId(), "PROCESSING", 1L, "FAILED", null, "CRASH_RECOVERY_NOT_FOUND", 1, null
        )).thenReturn(1);

        ReconciliationOutcome outcome = txService.applyReconciliationOutcome(transfer, decision);

        assertThat(outcome).isEqualTo(ReconciliationOutcome.FAILED);
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(idempotencyKeyRepository).markCompleted(
                eq(transfer.getUserId()), eq(transfer.getIdemKey()), eq(503), bodyCaptor.capture()
        );
        assertThat(bodyCaptor.getValue()).contains("CRASH_RECOVERY_NOT_FOUND");
        verify(outboxEventRepository, times(2)).save(any());
    }

    @Test
    void applyReconciliationOutcome_rescheduledSameStatus_updatesTransferWithoutWritingOutbox() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 3L);
        Instant nextCheck = Instant.now().plusSeconds(15);
        ReconciliationDecision decision = new ReconciliationDecision(
                TransferStatus.PENDING_VERIFY, null, null, 2, nextCheck, ReconciliationOutcome.RESCHEDULED, "503"
        );
        when(transferRepository.reconcileTransition(
                transfer.getId(), "PENDING_VERIFY", 3L, "PENDING_VERIFY", null, null, 2, nextCheck
        )).thenReturn(1);

        ReconciliationOutcome outcome = txService.applyReconciliationOutcome(transfer, decision);

        assertThat(outcome).isEqualTo(ReconciliationOutcome.RESCHEDULED);
        verify(outboxEventRepository, never()).save(any());
        verify(idempotencyKeyRepository, never()).markCompleted(any(), any(), anyInt(), any());
    }

    @Test
    void applyReconciliationOutcome_versionMismatch_returnsSkippedConcurrentWithoutOutbox() {
        Transfer transfer = transferInState(TransferStatus.PENDING_VERIFY, 2L);
        ReconciliationDecision decision = new ReconciliationDecision(
                TransferStatus.SUCCESS, "CORE-999", null, 1, null, ReconciliationOutcome.SUCCESS, null
        );
        when(transferRepository.reconcileTransition(
                any(), any(), anyLong(), any(), any(), any(), anyInt(), any()
        )).thenReturn(0);

        ReconciliationOutcome outcome = txService.applyReconciliationOutcome(transfer, decision);

        assertThat(outcome).isEqualTo(ReconciliationOutcome.SKIPPED_CONCURRENT);
        verify(outboxEventRepository, never()).save(any());
        verify(idempotencyKeyRepository, never()).markCompleted(any(), any(), anyInt(), any());
    }

    @Test
    void applyReconciliationOutcome_illegalTransition_throwsWithoutUpdatingDb() {
        Transfer transfer = transferInState(TransferStatus.PROCESSING, 1L);
        ReconciliationDecision decision = new ReconciliationDecision(
                TransferStatus.MANUAL_REVIEW, null, "RECON_MAX_ATTEMPTS_EXCEEDED", 5, null,
                ReconciliationOutcome.MANUAL_REVIEW, "err"
        );

        assertThatThrownBy(() -> txService.applyReconciliationOutcome(transfer, decision))
                .isInstanceOf(IllegalStateTransitionException.class);

        verify(transferRepository, never()).reconcileTransition(
                any(), any(), anyLong(), any(), any(), any(), anyInt(), any()
        );
    }

    private Transfer transferInState(TransferStatus status, long version) {
        Instant now = Instant.now();
        Transfer t = Transfer.initiateProcessing(
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "user-001",
                UUID.randomUUID(),
                "1000000001",
                "1000000002",
                new BigDecimal("1000000.00"),
                new BigDecimal("0.00"),
                "VND",
                "tx test",
                now,
                now.plusSeconds(5)
        );
        ReflectionTestUtils.setField(t, "status", status);
        ReflectionTestUtils.setField(t, "version", version);
        return t;
    }
}
