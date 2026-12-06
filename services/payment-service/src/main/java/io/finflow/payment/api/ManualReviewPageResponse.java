package io.finflow.payment.api;

import io.finflow.payment.domain.Transfer;
import org.springframework.data.domain.Page;

import java.util.List;

public record ManualReviewPageResponse(
        List<ManualReviewItemResponse> items,
        int page,
        int size,
        long totalElements
) {
    public static ManualReviewPageResponse from(Page<Transfer> transferPage) {
        List<ManualReviewItemResponse> items = transferPage.getContent().stream()
                .map(ManualReviewItemResponse::from)
                .toList();
        return new ManualReviewPageResponse(
                items,
                transferPage.getNumber(),
                transferPage.getSize(),
                transferPage.getTotalElements()
        );
    }
}
