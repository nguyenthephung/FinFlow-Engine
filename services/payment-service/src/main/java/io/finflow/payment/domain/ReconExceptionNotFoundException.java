package io.finflow.payment.domain;

public class ReconExceptionNotFoundException extends PaymentDomainException {

    public ReconExceptionNotFoundException(String exceptionId) {
        super("RECON_EXCEPTION_NOT_FOUND", "Reconciliation exception not found: " + exceptionId);
    }
}
