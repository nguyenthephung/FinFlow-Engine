package io.finflow.core.domain;

public class CoreTransactionNotFoundException extends CoreDomainException {
    public CoreTransactionNotFoundException(String externalRef) {
        super("CORE_TXN_NOT_FOUND", "Core transaction not found for externalRef: " + externalRef);
    }
}
