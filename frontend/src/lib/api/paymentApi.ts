import type {
  ApiResult,
  ApprovalPageResponse,
  ApprovalResponse,
  ApprovalStatus,
  CreateApprovalRequest,
  CreateTransferRequest,
  EodReconciliationSummary,
  ManualReviewPageResponse,
  OutboxRelayRunSummary,
  ReconExceptionPageResponse,
  ReconExceptionResponse,
  ReconExceptionStatus,
  ReconExceptionType,
  ReconcilerRunSummary,
  ResilienceStatusResponse,
  TransferPageResponse,
  TransferResponse,
  TransferXRayResponse,
  UpdateApprovalRequest,
} from '../../types/api';
import { apiRequest } from './http';

export function createTransfer(
  userId: string,
  idempotencyKey: string,
  payload: CreateTransferRequest,
): Promise<ApiResult<TransferResponse>> {
  return apiRequest<TransferResponse>('/api/v1/transfers', {
    method: 'POST',
    headers: {
      'Idempotency-Key': idempotencyKey,
      'X-User-Id': userId,
    },
    body: payload,
  });
}

export function listRecentTransfers(
  page = 0,
  size = 20,
): Promise<ApiResult<TransferPageResponse>> {
  return apiRequest<TransferPageResponse>(`/api/v1/transfers?page=${page}&size=${size}`);
}

export function getTransferXRay(transferId: string): Promise<ApiResult<TransferXRayResponse>> {
  return apiRequest<TransferXRayResponse>(
    `/api/v1/transfers/${encodeURIComponent(transferId)}/xray`,
  );
}

// --- Maker-Checker Approvals ---

export function listApprovals(params?: {
  status?: ApprovalStatus | 'ALL';
  makerId?: string;
  page?: number;
  size?: number;
}): Promise<ApiResult<ApprovalPageResponse>> {
  const qs = new URLSearchParams();
  if (params?.status && params.status !== 'ALL') qs.set('status', params.status);
  if (params?.makerId) qs.set('makerId', params.makerId);
  qs.set('page', String(params?.page ?? 0));
  qs.set('size', String(params?.size ?? 30));
  return apiRequest<ApprovalPageResponse>(`/api/v1/approvals?${qs.toString()}`);
}

export function createApproval(
  makerId: string,
  payload: CreateApprovalRequest,
): Promise<ApiResult<ApprovalResponse>> {
  return apiRequest<ApprovalResponse>('/api/v1/approvals', {
    method: 'POST',
    headers: { 'X-User-Id': makerId },
    body: payload,
  });
}

export function updateApproval(
  approvalId: string,
  makerId: string,
  payload: UpdateApprovalRequest,
): Promise<ApiResult<ApprovalResponse>> {
  return apiRequest<ApprovalResponse>(`/api/v1/approvals/${encodeURIComponent(approvalId)}`, {
    method: 'PUT',
    headers: { 'X-User-Id': makerId },
    body: payload,
  });
}

export function submitApproval(
  approvalId: string,
  makerId: string,
): Promise<ApiResult<ApprovalResponse>> {
  return apiRequest<ApprovalResponse>(
    `/api/v1/approvals/${encodeURIComponent(approvalId)}/submit`,
    {
      method: 'POST',
      headers: { 'X-User-Id': makerId },
    },
  );
}

export function approveApproval(
  approvalId: string,
  checkerId: string,
  reason?: string,
): Promise<ApiResult<ApprovalResponse>> {
  return apiRequest<ApprovalResponse>(
    `/api/v1/approvals/${encodeURIComponent(approvalId)}/approve`,
    {
      method: 'POST',
      headers: { 'X-User-Id': checkerId },
      body: reason ? { reason } : {},
    },
  );
}

export function rejectApproval(
  approvalId: string,
  checkerId: string,
  reason: string,
): Promise<ApiResult<ApprovalResponse>> {
  return apiRequest<ApprovalResponse>(
    `/api/v1/approvals/${encodeURIComponent(approvalId)}/reject`,
    {
      method: 'POST',
      headers: { 'X-User-Id': checkerId },
      body: { reason },
    },
  );
}

export function returnApproval(
  approvalId: string,
  checkerId: string,
  reason: string,
): Promise<ApiResult<ApprovalResponse>> {
  return apiRequest<ApprovalResponse>(
    `/api/v1/approvals/${encodeURIComponent(approvalId)}/return`,
    {
      method: 'POST',
      headers: { 'X-User-Id': checkerId },
      body: { reason },
    },
  );
}

// --- Resilience, Reconciler, Outbox, Manual Review ---

export function getResilienceStatus(): Promise<ApiResult<ResilienceStatusResponse>> {
  return apiRequest<ResilienceStatusResponse>('/api/v1/resilience/status');
}

export function triggerReconcilerRunOnce(
  operatorId = 'ops-console',
): Promise<ApiResult<ReconcilerRunSummary>> {
  return apiRequest<ReconcilerRunSummary>('/api/v1/reconciler/run-once', {
    method: 'POST',
    headers: { 'X-Operator-Id': operatorId },
  });
}

export function triggerOutboxRelayOnce(): Promise<ApiResult<OutboxRelayRunSummary>> {
  return apiRequest<OutboxRelayRunSummary>('/api/v1/outbox/relay-once', {
    method: 'POST',
  });
}

export function listManualReview(
  page = 0,
  size = 20,
): Promise<ApiResult<ManualReviewPageResponse>> {
  return apiRequest<ManualReviewPageResponse>(
    `/api/v1/transfers/manual-review?page=${page}&size=${size}`,
  );
}

export function resolveManualReview(
  transferId: string,
  operatorId: string,
  payload: { resolution: 'SUCCESS' | 'FAILED'; coreTxnId?: string; reason: string },
): Promise<ApiResult<TransferResponse>> {
  return apiRequest<TransferResponse>(
    `/api/v1/transfers/${encodeURIComponent(transferId)}/manual-resolve`,
    {
      method: 'POST',
      headers: { 'X-Operator-Id': operatorId },
      body: payload,
    },
  );
}

// --- EOD Reconciliation ---

export function triggerEodReconciliation(
  date?: string,
  operatorId = 'ops-console',
): Promise<ApiResult<EodReconciliationSummary>> {
  const qs = date ? `?date=${encodeURIComponent(date)}` : '';
  return apiRequest<EodReconciliationSummary>(`/api/v1/reconciliation/eod${qs}`, {
    method: 'POST',
    headers: { 'X-Operator-Id': operatorId },
  });
}

export function listReconExceptions(params?: {
  date?: string;
  status?: ReconExceptionStatus | 'ALL';
  type?: ReconExceptionType | 'ALL';
  page?: number;
  size?: number;
}): Promise<ApiResult<ReconExceptionPageResponse>> {
  const qs = new URLSearchParams();
  if (params?.date) qs.set('date', params.date);
  if (params?.status && params.status !== 'ALL') qs.set('status', params.status);
  if (params?.type && params.type !== 'ALL') qs.set('type', params.type);
  qs.set('page', String(params?.page ?? 0));
  qs.set('size', String(params?.size ?? 30));
  return apiRequest<ReconExceptionPageResponse>(`/api/v1/reconciliation/exceptions?${qs.toString()}`);
}

export function updateReconException(
  id: string,
  operatorId: string,
  payload: { status: ReconExceptionStatus; resolutionNote?: string },
): Promise<ApiResult<ReconExceptionResponse>> {
  return apiRequest<ReconExceptionResponse>(
    `/api/v1/reconciliation/exceptions/${encodeURIComponent(id)}`,
    {
      method: 'PATCH',
      headers: { 'X-Operator-Id': operatorId },
      body: payload,
    },
  );
}
