package io.finflow.payment.domain;

public class ApprovalAlreadyDecidedException extends PaymentDomainException {

    public ApprovalAlreadyDecidedException(String approvalId, ApprovalStatus currentStatus) {
        super(
                "APPROVAL_ALREADY_DECIDED",
                "Approval " + approvalId + " was already decided (current status: " + currentStatus + ")"
        );
    }

    public ApprovalAlreadyDecidedException(String approvalId) {
        super(
                "APPROVAL_ALREADY_DECIDED",
                "Approval " + approvalId + " was already decided or modified concurrently"
        );
    }
}
