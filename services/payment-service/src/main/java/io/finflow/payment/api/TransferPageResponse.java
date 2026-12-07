package io.finflow.payment.api;

import io.finflow.payment.domain.Transfer;
import org.springframework.data.domain.Page;

import java.util.List;

public record TransferPageResponse(
        List<TransferResponse> items,
        int page,
        int size,
        long totalElements
) {
    public static TransferPageResponse from(Page<Transfer> transferPage) {
        List<TransferResponse> items = transferPage.getContent().stream()
                .map(TransferResponse::from)
                .toList();
        return new TransferPageResponse(
                items,
                transferPage.getNumber(),
                transferPage.getSize(),
                transferPage.getTotalElements()
        );
    }
}
