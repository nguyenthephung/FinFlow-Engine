package io.finflow.payment.api;

import io.finflow.payment.application.ApprovalExecutionOutcome;
import io.finflow.payment.application.ApprovalOrchestrationService;
import io.finflow.payment.application.CreateApprovalCommand;
import io.finflow.payment.application.UpdateApprovalCommand;
import io.finflow.payment.domain.ApprovalStatus;
import io.finflow.payment.domain.TransferApproval;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/approvals")
public class ApprovalController {

    private final ApprovalOrchestrationService approvalService;

    public ApprovalController(ApprovalOrchestrationService approvalService) {
        this.approvalService = approvalService;
    }

    @PostMapping
    public ResponseEntity<ApprovalResponse> createApproval(
            @RequestHeader("X-User-Id") String makerId,
            @Valid @RequestBody CreateApprovalRequest request
    ) {
        CreateApprovalCommand cmd = new CreateApprovalCommand(
                makerId,
                request.fromAccount(),
                request.toAccount(),
                request.amount(),
                request.resolvedCurrency(),
                request.description(),
                request.isSubmitImmediately()
        );
        TransferApproval created = approvalService.create(cmd);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApprovalResponse.from(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApprovalResponse> updateApproval(
            @PathVariable String id,
            @RequestHeader("X-User-Id") String makerId,
            @Valid @RequestBody UpdateApprovalRequest request
    ) {
        UpdateApprovalCommand cmd = new UpdateApprovalCommand(
                request.fromAccount(),
                request.toAccount(),
                request.amount(),
                request.resolvedCurrency(),
                request.description()
        );
        return ResponseEntity.ok(ApprovalResponse.from(approvalService.edit(id, makerId, cmd)));
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<ApprovalResponse> submitApproval(
            @PathVariable String id,
            @RequestHeader("X-User-Id") String makerId
    ) {
        return ResponseEntity.ok(ApprovalResponse.from(approvalService.submit(id, makerId)));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<String> approveApproval(
            @PathVariable String id,
            @RequestHeader("X-User-Id") String checkerId,
            @Valid @RequestBody(required = false) ApprovalDecisionRequest request
    ) {
        String reason = request != null ? request.reason() : null;
        ApprovalExecutionOutcome outcome = approvalService.approve(id, checkerId, reason);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(outcome.isProblemJson() ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON);
        if (outcome.retryAfterSeconds() != null) {
            headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(outcome.retryAfterSeconds()));
        }
        return ResponseEntity.status(outcome.httpStatus())
                .headers(headers)
                .body(outcome.responseBodyJson());
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<ApprovalResponse> rejectApproval(
            @PathVariable String id,
            @RequestHeader("X-User-Id") String checkerId,
            @Valid @RequestBody ApprovalDecisionRequest request
    ) {
        return ResponseEntity.ok(ApprovalResponse.from(approvalService.reject(id, checkerId, request.reason())));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<ApprovalResponse> returnApproval(
            @PathVariable String id,
            @RequestHeader("X-User-Id") String checkerId,
            @Valid @RequestBody ApprovalDecisionRequest request
    ) {
        return ResponseEntity.ok(
                ApprovalResponse.from(approvalService.returnForEdit(id, checkerId, request.reason()))
        );
    }

    @GetMapping
    public ResponseEntity<ApprovalPageResponse> listApprovals(
            @RequestParam(required = false) ApprovalStatus status,
            @RequestParam(required = false) String makerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApprovalPageResponse.from(approvalService.list(status, makerId, page, size)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApprovalResponse> getApproval(@PathVariable String id) {
        return ResponseEntity.ok(ApprovalResponse.from(approvalService.get(id)));
    }
}
