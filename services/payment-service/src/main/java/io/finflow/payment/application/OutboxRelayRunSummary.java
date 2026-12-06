package io.finflow.payment.application;

public record OutboxRelayRunSummary(
        int claimed,
        int sent,
        int failed
) {
}
