package io.finflow.payment.domain;

import java.math.BigDecimal;

public class ApprovalThresholdNotMetException extends PaymentDomainException {

    private final BigDecimal thresholdVnd;

    public ApprovalThresholdNotMetException(BigDecimal thresholdVnd) {
        super(
                "APPROVAL_THRESHOLD_NOT_MET",
                "Maker-Checker approval is only for transfers strictly above " + thresholdVnd.toPlainString() + " VND."
        );
        this.thresholdVnd = thresholdVnd;
    }

    public BigDecimal getThresholdVnd() {
        return thresholdVnd;
    }
}
