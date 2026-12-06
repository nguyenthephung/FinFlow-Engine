package io.finflow.payment.domain;

import java.util.EnumSet;
import java.util.Set;

public enum ApprovalStatus {
    DRAFT,
    PENDING_APPROVAL,
    APPROVED,
    REJECTED,
    RETURNED;

    public boolean canTransitionTo(ApprovalStatus next) {
        if (next == null) {
            return false;
        }
        return switch (this) {
            case DRAFT, RETURNED -> EnumSet.of(PENDING_APPROVAL).contains(next);
            case PENDING_APPROVAL -> EnumSet.of(APPROVED, REJECTED, RETURNED).contains(next);
            case APPROVED, REJECTED -> Set.of().contains(next);
        };
    }

    public boolean isEditableByMaker() {
        return this == DRAFT || this == RETURNED;
    }

    public boolean isDecided() {
        return this == APPROVED || this == REJECTED || this == RETURNED;
    }
}
