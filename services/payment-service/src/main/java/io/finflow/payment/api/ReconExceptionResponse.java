package io.finflow.payment.api;

import io.finflow.payment.domain.ReconException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record ReconExceptionResponse(
        String id,
        LocalDate reconDate,
        String transferId,
        String type,
        String ourStatus,
        String coreStatus,
        BigDecimal ourAmount,
        BigDecimal coreAmount,
        String coreTxnId,
        String status,
        String resolutionNote,
        long version,
        Instant createdAt,
        Instant updatedAt
) {
    public static ReconExceptionResponse from(ReconException entity) {
        return new ReconExceptionResponse(
                entity.getId(),
                entity.getReconDate(),
                entity.getTransferId(),
                entity.getType().name(),
                entity.getOurStatus(),
                entity.getCoreStatus(),
                entity.getOurAmount(),
                entity.getCoreAmount(),
                entity.getCoreTxnId(),
                entity.getStatus().name(),
                entity.getResolutionNote(),
                entity.getVersion(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
