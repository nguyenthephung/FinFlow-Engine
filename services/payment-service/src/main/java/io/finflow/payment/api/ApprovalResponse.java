package io.finflow.payment.api;

import io.finflow.payment.domain.ApprovalStatus;
import io.finflow.payment.domain.TransferApproval;

import java.math.BigDecimal;
import java.time.Instant;

public record ApprovalResponse(
        String approvalId,
        String makerId,
        String checkerId,
        String fromAccount,
        String toAccount,
        BigDecimal amount,
        String currency,
        String description,
        ApprovalStatus status,
        String decisionReason,
        String transferId,
        long version,
        Instant createdAt,
        Instant updatedAt,
        Instant submittedAt,
        Instant decidedAt
) {
    public static ApprovalResponse from(TransferApproval approval) {
        return new ApprovalResponse(
                approval.getId(),
                approval.getMakerId(),
                approval.getCheckerId(),
                approval.getFromAccount(),
                approval.getToAccount(),
                approval.getAmount(),
                approval.getCurrency(),
                approval.getDescription(),
                approval.getStatus(),
                approval.getDecisionReason(),
                approval.getTransferId(),
                approval.getVersion(),
                approval.getCreatedAt(),
                approval.getUpdatedAt(),
                approval.getSubmittedAt(),
                approval.getDecidedAt()
        );
    }
}
