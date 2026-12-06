package io.finflow.payment.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TransferStatusTest {

    @Test
    void canTransitionTo_fromProcessing_allowsSuccessFailedPendingVerifyOnly() {
        assertThat(TransferStatus.PROCESSING.canTransitionTo(TransferStatus.SUCCESS)).isTrue();
        assertThat(TransferStatus.PROCESSING.canTransitionTo(TransferStatus.FAILED)).isTrue();
        assertThat(TransferStatus.PROCESSING.canTransitionTo(TransferStatus.PENDING_VERIFY)).isTrue();
        assertThat(TransferStatus.PROCESSING.canTransitionTo(TransferStatus.MANUAL_REVIEW)).isFalse();
        assertThat(TransferStatus.PROCESSING.canTransitionTo(TransferStatus.PROCESSING)).isFalse();
        assertThat(TransferStatus.PROCESSING.canTransitionTo(null)).isFalse();
    }

    @Test
    void canTransitionTo_fromPendingVerifyAndManualReview_enforcesStateMachine() {
        assertThat(TransferStatus.PENDING_VERIFY.canTransitionTo(TransferStatus.SUCCESS)).isTrue();
        assertThat(TransferStatus.PENDING_VERIFY.canTransitionTo(TransferStatus.FAILED)).isTrue();
        assertThat(TransferStatus.PENDING_VERIFY.canTransitionTo(TransferStatus.MANUAL_REVIEW)).isTrue();
        assertThat(TransferStatus.PENDING_VERIFY.canTransitionTo(TransferStatus.PROCESSING)).isFalse();

        assertThat(TransferStatus.MANUAL_REVIEW.canTransitionTo(TransferStatus.SUCCESS)).isTrue();
        assertThat(TransferStatus.MANUAL_REVIEW.canTransitionTo(TransferStatus.FAILED)).isTrue();
        assertThat(TransferStatus.MANUAL_REVIEW.canTransitionTo(TransferStatus.PENDING_VERIFY)).isFalse();
    }

    @Test
    void canTransitionTo_fromTerminalStates_alwaysReturnsFalse() {
        for (TransferStatus target : TransferStatus.values()) {
            assertThat(TransferStatus.SUCCESS.canTransitionTo(target)).isFalse();
            assertThat(TransferStatus.FAILED.canTransitionTo(target)).isFalse();
        }
    }
}
