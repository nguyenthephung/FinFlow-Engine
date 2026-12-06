package io.finflow.payment.domain;

public class IllegalStateTransitionException extends PaymentDomainException {
    public IllegalStateTransitionException(TransferStatus from, TransferStatus to) {
        super("ILLEGAL_STATE_TRANSITION", "Illegal transfer status transition: " + from + " -> " + to);
    }
}
