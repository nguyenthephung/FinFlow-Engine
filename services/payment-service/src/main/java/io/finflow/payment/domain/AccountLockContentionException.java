package io.finflow.payment.domain;

public class AccountLockContentionException extends PaymentDomainException {
    public AccountLockContentionException(String maskedAccount) {
        super("ACCOUNT_LOCK_CONTENTION", "Unable to acquire transfer lock for account " + maskedAccount + "; please retry.");
    }
}
