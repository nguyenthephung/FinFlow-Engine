package io.finflow.payment.application;

import io.finflow.payment.domain.ApprovalStatus;
import io.finflow.payment.domain.TransferApproval;
import io.finflow.payment.infrastructure.ApprovalLockManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApprovalOrchestrationServiceTest {

    private ApprovalLockManager lockManager;
    private ApprovalTxService approvalTxService;
    private TransferOrchestrationService transferOrchestrationService;
    private ApprovalOrchestrationService service;

    @BeforeEach
    void setUp() {
        lockManager = mock(ApprovalLockManager.class);
        approvalTxService = mock(ApprovalTxService.class);
        transferOrchestrationService = mock(TransferOrchestrationService.class);
        when(lockManager.acquire(any())).thenReturn(ApprovalLockManager.LockHandle.NO_OP);
        service = new ApprovalOrchestrationService(
                lockManager, approvalTxService, transferOrchestrationService, new ObjectMapper()
        );
    }

    @Test
    void approve_phase1Success_linksTransferAndReturns200WithApprovalAndTransfer() {
        UUID idemKey = UUID.randomUUID();
        TransferApproval approved = approvedRecord(idemKey, null);
        TransferApproval linked = approvedRecord(idemKey, "01JEX6B9Z8Y7X6W5V4U3T2S1R0");

        when(approvalTxService.approveApproval(approved.getId(), "checker-01", "ok")).thenReturn(approved);
        when(transferOrchestrationService.executeApprovedTransfer(any())).thenReturn(
                new TransferExecutionOutcome(
                        200,
                        "{\"transferId\":\"01JEX6B9Z8Y7X6W5V4U3T2S1R0\",\"status\":\"SUCCESS\"}",
                        false,
                        null,
                        "01JEX6B9Z8Y7X6W5V4U3T2S1R0"
                )
        );
        when(approvalTxService.linkTransfer(approved.getId(), "01JEX6B9Z8Y7X6W5V4U3T2S1R0")).thenReturn(linked);

        ApprovalExecutionOutcome outcome = service.approve(approved.getId(), "checker-01", "ok");

        assertThat(outcome.httpStatus()).isEqualTo(200);
        assertThat(outcome.responseBodyJson())
                .contains("\"approval\"")
                .contains("\"transfer\"")
                .contains("01JEX6B9Z8Y7X6W5V4U3T2S1R0");

        ArgumentCaptor<InitiateTransferCommand> cmdCaptor = ArgumentCaptor.forClass(InitiateTransferCommand.class);
        verify(transferOrchestrationService).executeApprovedTransfer(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().idempotencyKey()).isEqualTo(idemKey);
        assertThat(cmdCaptor.getValue().userId()).isEqualTo("maker-01");
    }

    @Test
    void approve_phase1CoreRejected422_keepsApprovedLinkedAndEnrichesProblemDetail() {
        UUID idemKey = UUID.randomUUID();
        TransferApproval approved = approvedRecord(idemKey, null);
        TransferApproval linked = approvedRecord(idemKey, "01JEX6B9Z8Y7X6W5V4U3T2S1R0");

        when(approvalTxService.approveApproval(approved.getId(), "checker-01", "ok")).thenReturn(approved);
        when(transferOrchestrationService.executeApprovedTransfer(any())).thenReturn(
                new TransferExecutionOutcome(
                        422,
                        "{\"status\":422,\"code\":\"INSUFFICIENT_FUNDS\",\"transferId\":\"01JEX6B9Z8Y7X6W5V4U3T2S1R0\"}",
                        false,
                        null,
                        "01JEX6B9Z8Y7X6W5V4U3T2S1R0"
                )
        );
        when(approvalTxService.linkTransfer(eq(approved.getId()), eq("01JEX6B9Z8Y7X6W5V4U3T2S1R0")))
                .thenReturn(linked);

        ApprovalExecutionOutcome outcome = service.approve(approved.getId(), "checker-01", "ok");

        assertThat(outcome.httpStatus()).isEqualTo(422);
        assertThat(outcome.isProblemJson()).isTrue();
        assertThat(outcome.responseBodyJson())
                .contains("\"approvalId\":\"" + approved.getId() + "\"")
                .contains("\"transferId\":\"01JEX6B9Z8Y7X6W5V4U3T2S1R0\"")
                .contains("INSUFFICIENT_FUNDS");
    }

    private TransferApproval approvedRecord(UUID idemKey, String transferId) {
        TransferApproval a = TransferApproval.create(
                "01JEX6A1B2C3D4E5F6G7H8J9K0",
                "maker-01",
                "1000000001",
                "1000000002",
                new BigDecimal("75000000.00"),
                "VND",
                "contract",
                true,
                idemKey,
                Instant.now()
        );
        ReflectionTestUtils.setField(a, "status", ApprovalStatus.APPROVED);
        ReflectionTestUtils.setField(a, "checkerId", "checker-01");
        ReflectionTestUtils.setField(a, "transferId", transferId);
        return a;
    }
}
