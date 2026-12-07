package io.finflow.payment.api;

import io.finflow.payment.application.InitiateTransferCommand;
import io.finflow.payment.application.ManualResolveCommand;
import io.finflow.payment.application.ManualReviewService;
import io.finflow.payment.application.TransferExecutionOutcome;
import io.finflow.payment.application.TransferOrchestrationService;
import io.finflow.payment.application.TransferQueryService;
import io.finflow.payment.domain.Transfer;
import io.finflow.payment.domain.UuidV4Validator;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/transfers")
public class TransferController {

    private final TransferOrchestrationService orchestrationService;
    private final TransferQueryService queryService;
    private final ManualReviewService manualReviewService;

    public TransferController(
            TransferOrchestrationService orchestrationService,
            TransferQueryService queryService,
            ManualReviewService manualReviewService
    ) {
        this.orchestrationService = orchestrationService;
        this.queryService = queryService;
        this.manualReviewService = manualReviewService;
    }

    @PostMapping
    public ResponseEntity<String> createTransfer(
            @RequestHeader("Idempotency-Key") String rawIdempotencyKey,
            @RequestHeader("X-User-Id") String userId,
            @Valid @RequestBody CreateTransferRequest request
    ) {
        UUID idemKey = UuidV4Validator.parseOrThrow(rawIdempotencyKey);
        InitiateTransferCommand command = new InitiateTransferCommand(
                userId.trim(),
                idemKey,
                request.fromAccount().trim(),
                request.toAccount().trim(),
                request.amount(),
                request.resolvedCurrency(),
                request.description()
        );

        TransferExecutionOutcome outcome = orchestrationService.execute(command);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(outcome.isProblemJson() ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON);
        if (outcome.idempotentReplayed()) {
            headers.set("X-Idempotent-Replayed", "true");
        }
        if (outcome.retryAfterSeconds() != null) {
            headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(outcome.retryAfterSeconds()));
        }

        return ResponseEntity.status(outcome.httpStatus())
                .headers(headers)
                .body(outcome.responseBodyJson());
    }

    @GetMapping
    public ResponseEntity<TransferPageResponse> listTransfers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(TransferPageResponse.from(queryService.listRecentTransfers(page, size)));
    }

    @GetMapping("/manual-review")
    public ResponseEntity<ManualReviewPageResponse> listManualReview(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ManualReviewPageResponse.from(manualReviewService.listManualReview(page, size)));
    }

    @PostMapping("/{id}/manual-resolve")
    public ResponseEntity<TransferResponse> manualResolve(
            @PathVariable String id,
            @RequestHeader("X-Operator-Id") String operatorId,
            @Valid @RequestBody ManualResolveRequest request
    ) {
        ManualResolveCommand cmd = new ManualResolveCommand(
                request.parseResolution(),
                request.coreTxnId(),
                request.reason()
        );
        Transfer resolved = manualReviewService.resolveManualReview(id, operatorId, cmd);
        return ResponseEntity.ok(TransferResponse.from(resolved));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TransferResponse> getTransfer(@PathVariable String id) {
        return ResponseEntity.ok(TransferResponse.from(queryService.getTransfer(id)));
    }

    @GetMapping("/{id}/xray")
    public ResponseEntity<TransferXRayResponse> getTransferXRay(@PathVariable String id) {
        return ResponseEntity.ok(TransferXRayResponse.from(queryService.getTransferXRay(id)));
    }
}
