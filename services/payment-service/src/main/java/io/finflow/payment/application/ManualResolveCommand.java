package io.finflow.payment.application;

import io.finflow.payment.domain.TransferStatus;

public record ManualResolveCommand(
        TransferStatus resolution,
        String coreTxnId,
        String reason
) {
}
