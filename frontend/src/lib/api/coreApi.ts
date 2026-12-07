import type {
  ApiResult,
  ChaosConfigResponse,
  ChaosMode,
  CoreAccountResponse,
  CoreTransferInquiryResponse,
} from '../../types/api';
import { apiRequest } from './http';

export function listCoreAccounts(): Promise<ApiResult<CoreAccountResponse[]>> {
  return apiRequest<CoreAccountResponse[]>('/core/accounts');
}

export function getCoreTransferByRef(
  externalRef: string,
): Promise<ApiResult<CoreTransferInquiryResponse>> {
  return apiRequest<CoreTransferInquiryResponse>(
    `/core/transfers?ref=${encodeURIComponent(externalRef)}`,
  );
}

export function getChaosConfig(): Promise<ApiResult<ChaosConfigResponse>> {
  return apiRequest<ChaosConfigResponse>('/chaos/config');
}

export function updateChaosConfig(
  mode: ChaosMode,
  delayMs: number,
): Promise<ApiResult<ChaosConfigResponse>> {
  return apiRequest<ChaosConfigResponse>('/chaos/config', {
    method: 'POST',
    body: { mode, delayMs },
  });
}
