package io.finflow.payment.application;

import io.finflow.payment.domain.IdempotencyKey;
import io.finflow.payment.domain.IdempotencyKeyId;
import io.finflow.payment.domain.OutboxEvent;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.TransferNotFoundException;
import io.finflow.payment.infrastructure.IdempotencyKeyRepository;
import io.finflow.payment.infrastructure.OutboxEventRepository;
import io.finflow.payment.infrastructure.TransferRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
public class TransferQueryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final TransferRepository transferRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final OutboxEventRepository outboxEventRepository;

    public TransferQueryService(
            TransferRepository transferRepository,
            IdempotencyKeyRepository idempotencyKeyRepository,
            OutboxEventRepository outboxEventRepository
    ) {
        this.transferRepository = transferRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional(readOnly = true)
    public Page<Transfer> listRecentTransfers(int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        return transferRepository.findAll(
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")))
        );
    }

    @Transactional(readOnly = true)
    public Transfer getTransfer(String transferId) {
        return transferRepository.findById(transferId)
                .orElseThrow(() -> new TransferNotFoundException(transferId));
    }

    @Transactional(readOnly = true)
    public TransferXRayData getTransferXRay(String transferId) {
        Transfer transfer = getTransfer(transferId);
        Optional<IdempotencyKey> idemKey = idempotencyKeyRepository.findById(
                new IdempotencyKeyId(transfer.getUserId(), transfer.getIdemKey())
        );
        List<OutboxEvent> outboxEvents = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(transferId);
        return new TransferXRayData(transfer, idemKey.orElse(null), outboxEvents);
    }

    public record TransferXRayData(
            Transfer transfer,
            IdempotencyKey idempotencyKey,
            List<OutboxEvent> outboxEvents
    ) {
    }
}
