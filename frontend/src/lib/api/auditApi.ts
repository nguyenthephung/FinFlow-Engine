import type {
  ApiResult,
  AuditChainResponse,
  AuditVerifyResponse,
} from '../../types/api';
import { apiRequest } from './http';

export function getAuditChain(params?: {
  topic?: string;
  partition?: number | null;
  aggregateId?: string;
  limit?: number;
}): Promise<ApiResult<AuditChainResponse>> {
  const qs = new URLSearchParams();
  qs.set('topic', params?.topic || 'audit.events');
  if (params?.partition !== null && params?.partition !== undefined) {
    qs.set('partition', String(params.partition));
  }
  if (params?.aggregateId) {
    qs.set('aggregateId', params.aggregateId);
  }
  qs.set('limit', String(params?.limit ?? 50));
  return apiRequest<AuditChainResponse>(`/api/v1/audit/chain?${qs.toString()}`);
}

export function verifyAuditChain(params?: {
  topic?: string;
  partition?: number | null;
}): Promise<ApiResult<AuditVerifyResponse>> {
  const qs = new URLSearchParams();
  qs.set('topic', params?.topic || 'audit.events');
  if (params?.partition !== null && params?.partition !== undefined) {
    qs.set('partition', String(params.partition));
  }
  return apiRequest<AuditVerifyResponse>(`/api/v1/audit/verify?${qs.toString()}`, {
    method: 'POST',
  });
}
