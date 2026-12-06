package io.finflow.payment.domain;

public class ApprovalNotFoundException extends PaymentDomainException {

    public ApprovalNotFoundException(String approvalId) {
        super("APPROVAL_NOT_FOUND", "Transfer approval not found: " + approvalId);
    }
}
