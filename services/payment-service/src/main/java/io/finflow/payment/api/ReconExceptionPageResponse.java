package io.finflow.payment.api;

import io.finflow.payment.domain.ReconException;
import org.springframework.data.domain.Page;

import java.util.List;

public record ReconExceptionPageResponse(
        List<ReconExceptionResponse> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public static ReconExceptionPageResponse from(Page<ReconException> page) {
        return new ReconExceptionPageResponse(
                page.getContent().stream().map(ReconExceptionResponse::from).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages()
        );
    }
}
