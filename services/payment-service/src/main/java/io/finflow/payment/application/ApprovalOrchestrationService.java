package io.finflow.payment.application;

import io.finflow.payment.api.ApprovalResponse;
import io.finflow.payment.domain.ApprovalStatus;
import io.finflow.payment.domain.TransferApproval;
import io.finflow.payment.infrastructure.ApprovalLockManager;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Orchestrates Maker-Checker operations WITHOUT holding a DB transaction across the Phase 1 Core call:
 * Step 0: Acquire Redisson lock finflow:lock:approval:{id} (outer lock)
 * Step 1: TX-Approve (conditional SQL UPDATE + APPROVAL_APPROVED outbox — commits)
 * Step 2: TransferOrchestrationService.executeApprovedTransfer(...) (outside DB TX, uses transfer_idem_key)
 * Step 3: TX-Link (bind transfer_id to transfer_approval)
 * Step 4: Release Redisson lock
 */
@Service
public class ApprovalOrchestrationService {

    private final ApprovalLockManager approvalLockManager;
    private final ApprovalTxService approvalTxService;
    private final TransferOrchestrationService transferOrchestrationService;
    private final ObjectMapper objectMapper;

    public ApprovalOrchestrationService(
            ApprovalLockManager approvalLockManager,
            ApprovalTxService approvalTxService,
            TransferOrchestrationService transferOrchestrationService,
            ObjectMapper objectMapper
    ) {
        this.approvalLockManager = approvalLockManager;
        this.approvalTxService = approvalTxService;
        this.transferOrchestrationService = transferOrchestrationService;
        this.objectMapper = objectMapper;
    }

    public TransferApproval create(CreateApprovalCommand cmd) {
        return approvalTxService.createApproval(cmd);
    }

    public TransferApproval edit(String approvalId, String makerId, UpdateApprovalCommand cmd) {
        return approvalTxService.editApproval(approvalId, makerId, cmd);
    }

    public TransferApproval submit(String approvalId, String makerId) {
        return approvalTxService.submitApproval(approvalId, makerId);
    }

    public TransferApproval get(String approvalId) {
        return approvalTxService.getApproval(approvalId);
    }

    public Page<TransferApproval> list(ApprovalStatus status, String makerId, int page, int size) {
        return approvalTxService.listApprovals(status, makerId, page, size);
    }

    public ApprovalExecutionOutcome approve(String approvalId, String checkerId, String reason) {
        try (ApprovalLockManager.LockHandle ignoredLock = approvalLockManager.acquire(approvalId)) {
            // Step 1: TX-Approve (commits immediately)
            TransferApproval approved = approvalTxService.approveApproval(approvalId, checkerId, reason);

            // Step 2: Execute Phase 1 sync transfer STRICTLY outside TX-Approve
            InitiateTransferCommand transferCmd = new InitiateTransferCommand(
                    approved.getMakerId(),
                    approved.getTransferIdemKey(),
                    approved.getFromAccount(),
                    approved.getToAccount(),
                    approved.getAmount(),
                    approved.getCurrency(),
                    approved.getDescription()
            );
            TransferExecutionOutcome transferOutcome =
                    transferOrchestrationService.executeApprovedTransfer(transferCmd);

            // Step 3: TX-Link transfer_id onto the APPROVED record
            TransferApproval linked = approvalTxService.linkTransfer(approvalId, transferOutcome.transferId());

            if (transferOutcome.httpStatus() == 200 || transferOutcome.httpStatus() == 202) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("approval", ApprovalResponse.from(linked));
                body.put("transfer", parseJsonNode(transferOutcome.responseBodyJson()));
                return new ApprovalExecutionOutcome(
                        transferOutcome.httpStatus(),
                        objectMapper.writeValueAsString(body),
                        transferOutcome.retryAfterSeconds()
                );
            }

            // 422 / 503: keep approval APPROVED & transferId linked; enrich ProblemDetail with approvalId + transferId
            String enrichedProblem = enrichProblemWithApprovalContext(
                    transferOutcome.responseBodyJson(),
                    linked.getId(),
                    transferOutcome.transferId()
            );
            return new ApprovalExecutionOutcome(
                    transferOutcome.httpStatus(),
                    enrichedProblem,
                    transferOutcome.retryAfterSeconds()
            );
        }
    }

    public TransferApproval reject(String approvalId, String checkerId, String reason) {
        try (ApprovalLockManager.LockHandle ignoredLock = approvalLockManager.acquire(approvalId)) {
            return approvalTxService.rejectApproval(approvalId, checkerId, reason);
        }
    }

    public TransferApproval returnForEdit(String approvalId, String checkerId, String reason) {
        try (ApprovalLockManager.LockHandle ignoredLock = approvalLockManager.acquire(approvalId)) {
            return approvalTxService.returnApproval(approvalId, checkerId, reason);
        }
    }

    private JsonNode parseJsonNode(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return objectMapper.readTree(json);
    }

    private String enrichProblemWithApprovalContext(String problemJson, String approvalId, String transferId) {
        try {
            JsonNode node = objectMapper.readTree(problemJson);
            if (node instanceof ObjectNode obj) {
                obj.put("approvalId", approvalId);
                if (transferId != null && !obj.hasNonNull("transferId")) {
                    obj.put("transferId", transferId);
                }
                return objectMapper.writeValueAsString(obj);
            }
        } catch (Exception ignored) {
            // Fall through to original JSON if not a JSON object
        }
        return problemJson;
    }
}
