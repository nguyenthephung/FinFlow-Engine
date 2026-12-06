package io.finflow.payment.domain;

import java.util.Set;

/**
 * State machine for EOD reconciliation exceptions:
 * OPEN -> INVESTIGATING | RESOLVED
 * INVESTIGATING -> RESOLVED
 * RESOLVED -> terminal
 */
public enum ReconExceptionStatus {
    OPEN,
    INVESTIGATING,
    RESOLVED;

    public boolean canTransitionTo(ReconExceptionStatus next) {
        if (next == null) {
            return false;
        }
        return allowedTargets().contains(next);
    }

    private Set<ReconExceptionStatus> allowedTargets() {
        return switch (this) {
            case OPEN -> Set.of(INVESTIGATING, RESOLVED);
            case INVESTIGATING -> Set.of(RESOLVED);
            case RESOLVED -> Set.of();
        };
    }
}
