package io.finflow.payment.domain;

public class InvalidApprovalStateException extends PaymentDomainException {

    public InvalidApprovalStateException(String message) {
        super("INVALID_APPROVAL_STATE", message);
    }
}
