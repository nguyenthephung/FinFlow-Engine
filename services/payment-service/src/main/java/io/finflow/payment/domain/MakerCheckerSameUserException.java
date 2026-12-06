package io.finflow.payment.domain;

public class MakerCheckerSameUserException extends PaymentDomainException {

    public MakerCheckerSameUserException(String approvalId) {
        super("MAKER_CHECKER_SAME_USER", "Checker must be a different user from Maker for approval " + approvalId);
    }
}
