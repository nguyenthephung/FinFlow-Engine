export type TransferStatus =
  | 'INIT'
  | 'PROCESSING'
  | 'SUCCESS'
  | 'FAILED'
  | 'PENDING_VERIFY'
  | 'MANUAL_REVIEW';

export type ApprovalStatus =
  | 'DRAFT'
  | 'PENDING_APPROVAL'
  | 'RETURNED'
  | 'APPROVED'
  | 'REJECTED';

export type IdempotencyStatus = 'IN_PROGRESS' | 'COMPLETED' | 'FAILED';

export type OutboxStatus = 'NEW' | 'SENT' | 'FAILED';

export type ChaosMode =
  | 'NORMAL'
  | 'HIGH_LATENCY'
  | 'TIMEOUT_AFTER_DEBIT'
  | 'CORE_DOWN';

export type AccountStatus = 'ACTIVE' | 'FROZEN' | 'CLOSED';

export type ReconExceptionStatus = 'OPEN' | 'INVESTIGATING' | 'RESOLVED';

export type ReconExceptionType =
  | 'MISSING_IN_CORE'
  | 'MISSING_IN_PAYMENT'
  | 'AMOUNT_MISMATCH'
  | 'STATUS_MISMATCH';

export type CircuitBreakerState =
  | 'CLOSED'
  | 'OPEN'
  | 'HALF_OPEN'
  | 'DISABLED'
  | 'FORCED_OPEN'
  | 'METRICS_ONLY';

export type NumericString = string | number;

export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  code?: string;
  errors?: Record<string, string>;
}

export interface ApiResult<T> {
  ok: boolean;
  status: number;
  data: T | null;
  problem: ProblemDetail | null;
  durationMs: number;
  traceId: string;
  idempotentReplayed: boolean;
  retryAfterSeconds: number | null;
}

// --- payment-service (:8081) ---

export interface CreateTransferRequest {
  fromAccount: string;
  toAccount: string;
  amount: string;
  currency: string;
  description?: string;
}

export interface TransferResponse {
  transferId: string;
  status: TransferStatus;
  fromAccount: string;
  toAccount: string;
  amount: NumericString;
  fee: NumericString;
  currency: string;
  coreTxnId: string | null;
  failCode: string | null;
  checkAttempts: number;
  createdAt: string;
  updatedAt: string;
}

export interface TransferPageResponse {
  items: TransferResponse[];
  page: number;
  size: number;
  totalElements: number;
}

export interface IdempotencyMetadata {
  status: IdempotencyStatus;
  responseCode: number | null;
  createdAt: string;
  updatedAt: string;
}

export interface OutboxEventSummary {
  id: string;
  topic: string;
  eventType: string;
  status: OutboxStatus;
  traceId: string | null;
  createdAt: string;
}

export interface TransferXRayResponse {
  transfer: TransferResponse;
  idempotency: IdempotencyMetadata | null;
  outboxEvents: OutboxEventSummary[];
}

export interface CreateApprovalRequest {
  fromAccount: string;
  toAccount: string;
  amount: string;
  currency: string;
  description?: string;
  submitImmediately?: boolean;
}

export interface UpdateApprovalRequest {
  fromAccount: string;
  toAccount: string;
  amount: string;
  currency: string;
  description?: string;
}

export interface ApprovalResponse {
  approvalId: string;
  makerId: string;
  checkerId: string | null;
  fromAccount: string;
  toAccount: string;
  amount: NumericString;
  currency: string;
  description: string | null;
  status: ApprovalStatus;
  decisionReason: string | null;
  transferId: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
  submittedAt: string | null;
  decidedAt: string | null;
}

export interface ApprovalPageResponse {
  items: ApprovalResponse[];
  page: number;
  size: number;
  totalElements: number;
}

export interface ReconcilerRunSummary {
  claimed: number;
  resolvedSuccess: number;
  resolvedFailed: number;
  rescheduled: number;
  escalatedManualReview: number;
  skippedConcurrent: number;
}

export interface OutboxRelayRunSummary {
  claimed: number;
  sent: number;
  failed: number;
}

export interface ManualReviewItemResponse {
  transferId: string;
  userId: string;
  status: TransferStatus;
  fromAccount: string;
  toAccount: string;
  amount: NumericString;
  fee: NumericString;
  currency: string;
  coreTxnId: string | null;
  failCode: string | null;
  checkAttempts: number;
  createdAt: string;
  updatedAt: string;
}

export interface ManualReviewPageResponse {
  items: ManualReviewItemResponse[];
  page: number;
  size: number;
  totalElements: number;
}

export interface ResilienceStatusResponse {
  circuitBreaker: {
    name: string;
    state: CircuitBreakerState;
    failureRate: number;
    bufferedCalls: number;
    failedCalls: number;
    notPermittedCalls: number;
    slidingWindowSize: number;
    failureRateThreshold: number;
  };
  bulkhead: {
    name: string;
    availableConcurrentCalls: number;
    maxAllowedConcurrentCalls: number;
  };
  timestamp: string;
}

export interface EodReconciliationSummary {
  reconDate: string;
  paymentTransfersChecked: number;
  coreEntriesChecked: number;
  matchedCount: number;
  exceptionsDetected: number;
  newExceptionsRecorded: number;
  breakdown: Record<string, number>;
  executedAt: string;
}

export interface ReconExceptionResponse {
  id: string;
  reconDate: string;
  transferId: string;
  type: ReconExceptionType;
  ourStatus: string | null;
  coreStatus: string | null;
  ourAmount: NumericString | null;
  coreAmount: NumericString | null;
  coreTxnId: string | null;
  status: ReconExceptionStatus;
  resolutionNote: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface ReconExceptionPageResponse {
  items: ReconExceptionResponse[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

// --- mock-core-esb (:8082) ---

export interface CoreAccountResponse {
  accountNo: string;
  ownerName: string;
  balance: NumericString;
  currency: string;
  status: AccountStatus;
  updatedAt: string;
}

export interface CoreTransferInquiryResponse {
  coreTxnId: string;
  externalRef: string;
  fromAccount: string;
  toAccount: string;
  amount: NumericString;
  currency: string;
  status: string;
  processedAt: string;
}

export interface ChaosConfigResponse {
  mode: ChaosMode;
  delayMs: number;
  updatedAt: string;
}

// --- notification-service (:8083) ---

export interface InboxItemResponse {
  id: string;
  userId: string;
  eventId: string;
  transferId: string;
  eventType: string;
  title: string;
  body: string;
  traceId: string | null;
  createdAt: string;
  readAt: string | null;
}

export interface InboxPageResponse {
  items: InboxItemResponse[];
  unreadCount: number;
  page: number;
  size: number;
  totalElements: number;
}

export interface NotificationLogResponse {
  eventId: string;
  channel: string;
  status: string;
  attempts: number;
  sentAt: string | null;
  lastError: string | null;
}

// --- audit-service (:8084) ---

export interface VerifyError {
  errorType: string;
  objectKey: string | null;
  lineNumber: number | null;
  offset: number | null;
  expectedHash: string | null;
  actualHash: string | null;
  detail: string | null;
}

export interface PartitionVerifyReport {
  partition: number;
  status: string;
  filesVerified: number;
  recordsVerified: number;
  headHash: string | null;
  errors: VerifyError[];
}

export interface AuditVerifyResponse {
  status: 'VALID' | 'TAMPERED' | string;
  topic: string;
  verifiedAt: string;
  totalFilesVerified: number;
  totalRecordsVerified: number;
  partitions: PartitionVerifyReport[];
}

export interface AuditChainRecordView {
  objectKey: string;
  offset: number;
  partition: number;
  prevHash: string;
  hash: string;
  record: Record<string, unknown> | null;
}

export interface CheckpointSummary {
  topic: string;
  partition: number;
  lastOffset: number;
  lastHash: string;
  lastObjectKey: string;
  totalRecords: number;
  updatedAt: string;
}

export interface AuditChainResponse {
  topic: string;
  count: number;
  records: AuditChainRecordView[];
  checkpoints: CheckpointSummary[];
}

// --- Aggregated X-Ray (Tab 3) ---

export interface AggregatedXRay {
  transferId: string;
  traceId: string | null;
  payment: ApiResult<TransferXRayResponse>;
  core: ApiResult<CoreTransferInquiryResponse>;
  notifications: Array<{
    eventId: string;
    topic: string;
    eventType: string;
    logs: NotificationLogResponse[];
    error: string | null;
  }>;
  audit: ApiResult<AuditChainResponse>;
  fetchedAt: string;
}
