package io.finflow.payment.domain;

public class ApprovalLockContentionException extends PaymentDomainException {

    public ApprovalLockContentionException(String approvalId) {
        super("APPROVAL_LOCK_CONTENTION", "Approval " + approvalId + " is currently being processed by another checker");
    }
}
