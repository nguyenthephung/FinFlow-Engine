package io.finflow.core.domain;

public class CoreInsufficientFundsException extends CoreDomainException {
    public CoreInsufficientFundsException(String maskedAccount) {
        super("CORE_INSUFFICIENT_FUNDS", "Insufficient funds on core account " + maskedAccount);
    }
}
