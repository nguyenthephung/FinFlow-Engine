import type {
  ApiResult,
  InboxItemResponse,
  InboxPageResponse,
  NotificationLogResponse,
} from '../../types/api';
import { apiRequest } from './http';

export function getInbox(
  userId: string,
  options?: { unreadOnly?: boolean; page?: number; size?: number },
): Promise<ApiResult<InboxPageResponse>> {
  const qs = new URLSearchParams();
  if (options?.unreadOnly) qs.set('unreadOnly', 'true');
  qs.set('page', String(options?.page ?? 0));
  qs.set('size', String(options?.size ?? 30));
  return apiRequest<InboxPageResponse>(`/api/v1/notifications/inbox?${qs.toString()}`, {
    headers: { 'X-User-Id': userId },
  });
}

export function markInboxItemRead(
  id: string,
  userId: string,
): Promise<ApiResult<InboxItemResponse>> {
  return apiRequest<InboxItemResponse>(
    `/api/v1/notifications/inbox/${encodeURIComponent(id)}/read`,
    {
      method: 'POST',
      headers: { 'X-User-Id': userId },
    },
  );
}

export function getNotificationLogs(
  eventId: string,
): Promise<ApiResult<NotificationLogResponse[]>> {
  return apiRequest<NotificationLogResponse[]>(
    `/api/v1/notifications/logs?eventId=${encodeURIComponent(eventId)}`,
  );
}
