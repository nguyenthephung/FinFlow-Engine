package io.finflow.payment.application;

import io.finflow.payment.domain.Transfer;

public record Tx1Result(
        boolean replayed,
        Transfer transfer,
        Integer replayedStatusCode,
        String replayedResponseBody
) {
    public static Tx1Result started(Transfer transfer) {
        return new Tx1Result(false, transfer, null, null);
    }

    public static Tx1Result replayed(int statusCode, String responseBody) {
        return new Tx1Result(true, null, statusCode, responseBody);
    }
}
