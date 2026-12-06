package io.finflow.payment.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovalStatusTest {

    @Test
    void canTransitionTo_allowedTransitions_returnsTrue() {
        assertThat(ApprovalStatus.DRAFT.canTransitionTo(ApprovalStatus.PENDING_APPROVAL)).isTrue();
        assertThat(ApprovalStatus.RETURNED.canTransitionTo(ApprovalStatus.PENDING_APPROVAL)).isTrue();
        assertThat(ApprovalStatus.PENDING_APPROVAL.canTransitionTo(ApprovalStatus.APPROVED)).isTrue();
        assertThat(ApprovalStatus.PENDING_APPROVAL.canTransitionTo(ApprovalStatus.REJECTED)).isTrue();
        assertThat(ApprovalStatus.PENDING_APPROVAL.canTransitionTo(ApprovalStatus.RETURNED)).isTrue();
    }

    @Test
    void canTransitionTo_disallowedAndTerminalTransitions_returnsFalse() {
        assertThat(ApprovalStatus.DRAFT.canTransitionTo(ApprovalStatus.APPROVED)).isFalse();
        assertThat(ApprovalStatus.DRAFT.canTransitionTo(ApprovalStatus.REJECTED)).isFalse();
        assertThat(ApprovalStatus.RETURNED.canTransitionTo(ApprovalStatus.APPROVED)).isFalse();
        assertThat(ApprovalStatus.APPROVED.canTransitionTo(ApprovalStatus.REJECTED)).isFalse();
        assertThat(ApprovalStatus.APPROVED.canTransitionTo(ApprovalStatus.PENDING_APPROVAL)).isFalse();
        assertThat(ApprovalStatus.REJECTED.canTransitionTo(ApprovalStatus.APPROVED)).isFalse();
        assertThat(ApprovalStatus.PENDING_APPROVAL.canTransitionTo(null)).isFalse();
    }
}
