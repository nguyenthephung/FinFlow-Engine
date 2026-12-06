package io.finflow.payment.domain;

public class InvalidReconExceptionStateException extends PaymentDomainException {

    public InvalidReconExceptionStateException(String message) {
        super("INVALID_RECON_EXCEPTION_STATE", message);
    }
}
