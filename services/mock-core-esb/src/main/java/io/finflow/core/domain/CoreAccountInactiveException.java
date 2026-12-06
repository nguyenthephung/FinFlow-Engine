package io.finflow.core.domain;

public class CoreAccountInactiveException extends CoreDomainException {
    public CoreAccountInactiveException(String maskedAccount, AccountStatus status) {
        super("CORE_ACCOUNT_INACTIVE", "Core account " + maskedAccount + " is not ACTIVE (status=" + status + ")");
    }
}
