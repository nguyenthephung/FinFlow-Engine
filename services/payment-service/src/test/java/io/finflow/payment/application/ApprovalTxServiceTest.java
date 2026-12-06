package io.finflow.payment.application;

import io.finflow.payment.config.FinflowProperties;
import io.finflow.payment.domain.ApprovalAlreadyDecidedException;
import io.finflow.payment.domain.ApprovalMakerMismatchException;
import io.finflow.payment.domain.ApprovalStatus;
import io.finflow.payment.domain.ApprovalThresholdNotMetException;
import io.finflow.payment.domain.MakerCheckerSameUserException;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.TransferApproval;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferApprovalRepository;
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

class ApprovalTxServiceTest {

    private TransferApprovalRepository approvalRepository;
    private OutboxEventRepository outboxEventRepository;
    private ApprovalTxService txService;

    @BeforeEach
    void setUp() {
        approvalRepository = mock(TransferApprovalRepository.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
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
        txService = new ApprovalTxService(
                approvalRepository, outboxEventRepository, props, new ObjectMapper(), new SimpleMeterRegistry()
        );
    }

    @Test
    void createApproval_amountAtOrBelowThreshold_throwsThresholdNotMet() {
        CreateApprovalCommand cmd = new CreateApprovalCommand(
                "maker-01", "1000000001", "1000000002",
                new BigDecimal("50000000.00"), "VND", "exact 50M", false
        );

        assertThatThrownBy(() -> txService.createApproval(cmd))
                .isInstanceOf(ApprovalThresholdNotMetException.class);
        verify(approvalRepository, never()).saveAndFlush(any());
    }

    @Test
    void createApproval_submitImmediatelyTrue_persistsPendingApprovalAndWritesTwoAuditEvents() {
        CreateApprovalCommand cmd = new CreateApprovalCommand(
                "maker-01", "1000000001", "1000000002",
                new BigDecimal("75000000.00"), "VND", "equipment", true
        );

        TransferApproval created = txService.createApproval(cmd);

        assertThat(created.getStatus()).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
        assertThat(created.getTransferIdemKey()).isNotNull();
        assertThat(created.getSubmittedAt()).isNotNull();
        verify(approvalRepository).saveAndFlush(any());
        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository, times(2)).save(captor.capture());
        assertThat(captor.getAllValues().get(0).getEventType()).isEqualTo("APPROVAL_CREATED");
        assertThat(captor.getAllValues().get(0).getPayload()).contains("****0001").doesNotContain("1000000001");
        assertThat(captor.getAllValues().get(1).getEventType()).isEqualTo("APPROVAL_SUBMITTED");
    }

    @Test
    void approveApproval_checkerEqualsMaker_throws403SameUserWithoutUpdatingDb() {
        TransferApproval pending = sampleApproval(ApprovalStatus.PENDING_APPROVAL, "maker-01", 1L);
        when(approvalRepository.findById(pending.getId())).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> txService.approveApproval(pending.getId(), "maker-01", "self approve"))
                .isInstanceOf(MakerCheckerSameUserException.class);

        verify(approvalRepository, never()).decideApproval(any(), anyLong(), any(), any(), any());
    }

    @Test
    void approveApproval_concurrentVersionMismatch_throwsApprovalAlreadyDecided() {
        TransferApproval pending = sampleApproval(ApprovalStatus.PENDING_APPROVAL, "maker-01", 1L);
        when(approvalRepository.findById(pending.getId())).thenReturn(Optional.of(pending));
        when(approvalRepository.decideApproval(pending.getId(), 1L, "APPROVED", "checker-02", "ok"))
                .thenReturn(0);

        assertThatThrownBy(() -> txService.approveApproval(pending.getId(), "checker-02", "ok"))
                .isInstanceOf(ApprovalAlreadyDecidedException.class);

        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    void submitApproval_differentMaker_throwsApprovalMakerMismatch() {
        TransferApproval draft = sampleApproval(ApprovalStatus.DRAFT, "maker-01", 0L);
        when(approvalRepository.findById(draft.getId())).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> txService.submitApproval(draft.getId(), "maker-99"))
                .isInstanceOf(ApprovalMakerMismatchException.class);
    }

    private TransferApproval sampleApproval(ApprovalStatus status, String makerId, long version) {
        TransferApproval a = TransferApproval.create(
                "01JEX6A1B2C3D4E5F6G7H8J9K0",
                makerId,
                "1000000001",
                "1000000002",
                new BigDecimal("75000000.00"),
                "VND",
                "contract",
                status == ApprovalStatus.PENDING_APPROVAL,
                UUID.randomUUID(),
                Instant.now()
        );
        ReflectionTestUtils.setField(a, "status", status);
        ReflectionTestUtils.setField(a, "version", version);
        return a;
    }
}
