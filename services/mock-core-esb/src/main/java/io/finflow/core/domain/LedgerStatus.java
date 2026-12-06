package io.finflow.core.domain;

public enum LedgerStatus {
    POSTED,
    REVERSED;

    public boolean canTransitionTo(LedgerStatus next) {
        return this == POSTED && next == REVERSED;
    }
}
