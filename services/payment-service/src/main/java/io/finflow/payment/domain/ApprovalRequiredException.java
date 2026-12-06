package io.finflow.payment.domain;

import java.math.BigDecimal;

public class ApprovalRequiredException extends PaymentDomainException {

    private final BigDecimal thresholdVnd;

    public ApprovalRequiredException(BigDecimal thresholdVnd) {
        super(
                "APPROVAL_REQUIRED",
                "Transfers above " + thresholdVnd.toPlainString()
                        + " VND require Maker-Checker approval via POST /api/v1/approvals."
        );
        this.thresholdVnd = thresholdVnd;
    }

    public BigDecimal getThresholdVnd() {
        return thresholdVnd;
    }
}
