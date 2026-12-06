package io.finflow.payment.domain;

public class InvalidTransferStateException extends PaymentDomainException {

    public InvalidTransferStateException(String message) {
        super("INVALID_TRANSFER_STATE", message);
    }
}
