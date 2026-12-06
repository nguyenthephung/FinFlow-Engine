package io.finflow.core.domain;

public class CoreAccountNotFoundException extends CoreDomainException {
    public CoreAccountNotFoundException(String maskedAccount) {
        super("CORE_ACCOUNT_NOT_FOUND", "Core account not found: " + maskedAccount);
    }
}
