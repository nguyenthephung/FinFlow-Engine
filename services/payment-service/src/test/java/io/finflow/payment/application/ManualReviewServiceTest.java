package io.finflow.payment.application;

import io.finflow.payment.domain.InvalidTransferStateException;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.PaymentValidationException;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferStatus;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ManualReviewServiceTest {

    private TransferRepository transferRepository;
    private OutboxEventRepository outboxEventRepository;
    private SimpleMeterRegistry meterRegistry;
    private ManualReviewService service;

    @BeforeEach
    void setUp() {
        transferRepository = mock(TransferRepository.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        meterRegistry = new SimpleMeterRegistry();
        service = new ManualReviewService(
                transferRepository, outboxEventRepository, new ObjectMapper(), meterRegistry
        );
    }

    @Test
    void resolveManualReview_toSuccess_updatesStatusAndWritesMaskedOutboxAndAudit() {
        Transfer before = transferInState(TransferStatus.MANUAL_REVIEW, 5L);
        Transfer after = transferInState(TransferStatus.SUCCESS, 6L);
        ReflectionTestUtils.setField(after, "coreTxnId", "CORE-MANUAL-001");

        when(transferRepository.findById(before.getId())).thenReturn(Optional.of(before), Optional.of(after));
        when(transferRepository.transitionStatus(
                before.getId(), "MANUAL_REVIEW", 5L, "SUCCESS", "CORE-MANUAL-001", null, null
        )).thenReturn(1);

        Transfer resolved = service.resolveManualReview(
                before.getId(),
                "ops-01",
                new ManualResolveCommand(TransferStatus.SUCCESS, "CORE-MANUAL-001", "Verified on core ledger")
        );

        assertThat(resolved.getStatus()).isEqualTo(TransferStatus.SUCCESS);
        assertThat(resolved.getCoreTxnId()).isEqualTo("CORE-MANUAL-001");

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository, times(2)).save(captor.capture());
        List<OutboxEvent> events = captor.getAllValues();
        assertThat(events.get(0).getTopic()).isEqualTo("transfer.events");
        assertThat(events.get(0).getEventType()).isEqualTo("TRANSFER_COMPLETED");
        assertThat(events.get(0).getPayload()).contains("****0001").doesNotContain("1000000001");
        assertThat(events.get(1).getTopic()).isEqualTo("audit.events");
        assertThat(events.get(1).getPayload())
                .contains("\"actorId\":\"ops-01\"")
                .contains("TRANSFER_MANUAL_RESOLVED")
                .contains("Verified on core ledger");
    }

    @Test
    void resolveManualReview_toFailed_setsManualResolvedFailedAndWritesOutbox() {
        Transfer before = transferInState(TransferStatus.MANUAL_REVIEW, 5L);
        Transfer after = transferInState(TransferStatus.FAILED, 6L);
        ReflectionTestUtils.setField(after, "failCode", "MANUAL_RESOLVED_FAILED");

        when(transferRepository.findById(before.getId())).thenReturn(Optional.of(before), Optional.of(after));
        when(transferRepository.transitionStatus(
                before.getId(), "MANUAL_REVIEW", 5L, "FAILED", null, "MANUAL_RESOLVED_FAILED", null
        )).thenReturn(1);

        Transfer resolved = service.resolveManualReview(
                before.getId(),
                "ops-02",
                new ManualResolveCommand(TransferStatus.FAILED, null, "Not posted on core")
        );

        assertThat(resolved.getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(resolved.getFailCode()).isEqualTo("MANUAL_RESOLVED_FAILED");
        verify(outboxEventRepository, times(2)).save(any());
    }

    @Test
    void resolveManualReview_notInManualReviewState_throwsInvalidTransferState() {
        Transfer transfer = transferInState(TransferStatus.SUCCESS, 3L);
        when(transferRepository.findById(transfer.getId())).thenReturn(Optional.of(transfer));

        assertThatThrownBy(() -> service.resolveManualReview(
                transfer.getId(),
                "ops-01",
                new ManualResolveCommand(TransferStatus.FAILED, null, "late resolve")
        )).isInstanceOf(InvalidTransferStateException.class);

        verify(transferRepository, never()).transitionStatus(any(), any(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void resolveManualReview_concurrentUpdate_throwsInvalidTransferState() {
        Transfer transfer = transferInState(TransferStatus.MANUAL_REVIEW, 5L);
        when(transferRepository.findById(transfer.getId())).thenReturn(Optional.of(transfer));
        when(transferRepository.transitionStatus(any(), any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(0);

        assertThatThrownBy(() -> service.resolveManualReview(
                transfer.getId(),
                "ops-01",
                new ManualResolveCommand(TransferStatus.FAILED, null, "race resolve")
        )).isInstanceOf(InvalidTransferStateException.class);

        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    void resolveManualReview_invalidInputs_throwsPaymentValidationException() {
        assertThatThrownBy(() -> service.resolveManualReview(
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "   ",
                new ManualResolveCommand(TransferStatus.FAILED, null, "reason")
        )).isInstanceOf(PaymentValidationException.class);

        assertThatThrownBy(() -> service.resolveManualReview(
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "ops-01",
                new ManualResolveCommand(TransferStatus.SUCCESS, null, "missing coreTxnId")
        )).isInstanceOf(PaymentValidationException.class);

        assertThatThrownBy(() -> service.resolveManualReview(
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "ops-01",
                new ManualResolveCommand(TransferStatus.FAILED, "CORE-SHOULD-BE-EMPTY", "invalid coreTxnId")
        )).isInstanceOf(PaymentValidationException.class);

        assertThatThrownBy(() -> service.resolveManualReview(
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "ops-01",
                new ManualResolveCommand(TransferStatus.PENDING_VERIFY, null, "invalid resolution")
        )).isInstanceOf(PaymentValidationException.class);
    }

    private Transfer transferInState(TransferStatus status, long version) {
        Instant now = Instant.now();
        Transfer t = Transfer.initiateProcessing(
                "01JEX5K9Q1A2B3C4D5E6F7G8H9",
                "user-001",
                UUID.randomUUID(),
                "1000000001",
                "1000000002",
                new BigDecimal("1500000.00"),
                new BigDecimal("0.00"),
                "VND",
                "manual review test",
                now,
                null
        );
        ReflectionTestUtils.setField(t, "status", status);
        ReflectionTestUtils.setField(t, "version", version);
        return t;
    }
}
