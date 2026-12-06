package io.finflow.core.domain;

/**
 * Masks account numbers before logging to prevent PII leakage.
 */
public final class AccountMasker {

    private AccountMasker() {
    }

    public static String mask(String accountNo) {
        if (accountNo == null || accountNo.length() <= 4) {
            return "****";
        }
        return "****" + accountNo.substring(accountNo.length() - 4);
    }
}
