package io.finflow.payment.domain;

public class CoreTxnNotFoundException extends PaymentDomainException {

    public CoreTxnNotFoundException(String externalRef) {
        super("CORE_TXN_NOT_FOUND", "Core transaction not found for externalRef " + externalRef);
    }
}
