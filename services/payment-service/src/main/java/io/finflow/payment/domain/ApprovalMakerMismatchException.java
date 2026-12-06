package io.finflow.payment.domain;

public class ApprovalMakerMismatchException extends PaymentDomainException {

    public ApprovalMakerMismatchException(String approvalId) {
        super("APPROVAL_MAKER_MISMATCH", "Only the original Maker may edit or submit approval " + approvalId);
    }
}
