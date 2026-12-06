package io.finflow.payment.domain;

import java.util.EnumSet;
import java.util.Set;

public enum TransferStatus {
    PROCESSING,
    PENDING_VERIFY,
    MANUAL_REVIEW,
    SUCCESS,
    FAILED;

    public boolean canTransitionTo(TransferStatus next) {
        if (next == null) {
            return false;
        }
        return switch (this) {
            case PROCESSING -> EnumSet.of(SUCCESS, FAILED, PENDING_VERIFY).contains(next);
            case PENDING_VERIFY -> EnumSet.of(SUCCESS, FAILED, MANUAL_REVIEW).contains(next);
            case MANUAL_REVIEW -> EnumSet.of(SUCCESS, FAILED).contains(next);
            case SUCCESS, FAILED -> Set.of().contains(next);
        };
    }

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED;
    }
}
