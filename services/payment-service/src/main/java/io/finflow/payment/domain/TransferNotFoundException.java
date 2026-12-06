package io.finflow.payment.domain;

public class TransferNotFoundException extends PaymentDomainException {
    public TransferNotFoundException(String transferId) {
        super("TRANSFER_NOT_FOUND", "Transfer not found: " + transferId);
    }
}
