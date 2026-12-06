package io.finflow.payment.api;

import io.finflow.payment.domain.TransferApproval;
import org.springframework.data.domain.Page;

import java.util.List;

public record ApprovalPageResponse(
        List<ApprovalResponse> items,
        int page,
        int size,
        long totalElements
) {
    public static ApprovalPageResponse from(Page<TransferApproval> approvalPage) {
        List<ApprovalResponse> items = approvalPage.getContent().stream()
                .map(ApprovalResponse::from)
                .toList();
        return new ApprovalPageResponse(
                items,
                approvalPage.getNumber(),
                approvalPage.getSize(),
                approvalPage.getTotalElements()
        );
    }
}
