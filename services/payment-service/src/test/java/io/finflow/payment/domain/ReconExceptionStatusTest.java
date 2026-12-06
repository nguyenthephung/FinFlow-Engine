package io.finflow.payment.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReconExceptionStatusTest {

    @Test
    void canTransitionTo_openToInvestigatingAndResolved_allowed() {
        assertThat(ReconExceptionStatus.OPEN.canTransitionTo(ReconExceptionStatus.INVESTIGATING)).isTrue();
        assertThat(ReconExceptionStatus.OPEN.canTransitionTo(ReconExceptionStatus.RESOLVED)).isTrue();
        assertThat(ReconExceptionStatus.OPEN.canTransitionTo(ReconExceptionStatus.OPEN)).isFalse();
    }

    @Test
    void canTransitionTo_investigatingToResolved_allowed() {
        assertThat(ReconExceptionStatus.INVESTIGATING.canTransitionTo(ReconExceptionStatus.RESOLVED)).isTrue();
        assertThat(ReconExceptionStatus.INVESTIGATING.canTransitionTo(ReconExceptionStatus.OPEN)).isFalse();
        assertThat(ReconExceptionStatus.INVESTIGATING.canTransitionTo(ReconExceptionStatus.INVESTIGATING)).isFalse();
    }

    @Test
    void canTransitionTo_resolvedIsTerminal_rejected() {
        assertThat(ReconExceptionStatus.RESOLVED.canTransitionTo(ReconExceptionStatus.OPEN)).isFalse();
        assertThat(ReconExceptionStatus.RESOLVED.canTransitionTo(ReconExceptionStatus.INVESTIGATING)).isFalse();
        assertThat(ReconExceptionStatus.RESOLVED.canTransitionTo(ReconExceptionStatus.RESOLVED)).isFalse();
        assertThat(ReconExceptionStatus.RESOLVED.canTransitionTo(null)).isFalse();
    }
}
