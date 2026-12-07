import type { AggregatedXRay } from '../../types/api';
import { getAuditChain } from './auditApi';
import { getCoreTransferByRef } from './coreApi';
import { getNotificationLogs } from './notificationApi';
import { getTransferXRay } from './paymentApi';

/**
 * Aggregates end-to-end 6-stage transaction telemetry across all 4 backend services
 * without violating service DB boundaries (HTTP read fan-out only).
 */
export async function fetchAggregatedXRay(transferId: string): Promise<AggregatedXRay> {
  const trimmed = transferId.trim();

  const [payment, core, audit] = await Promise.all([
    getTransferXRay(trimmed),
    getCoreTransferByRef(trimmed),
    getAuditChain({ topic: 'audit.events', aggregateId: trimmed, limit: 50 }),
  ]);

  const outboxEvents = payment.data?.outboxEvents ?? [];
  const transferTopicEvents = outboxEvents.filter((e) => e.topic === 'transfer.events');
  const eventsToQuery = transferTopicEvents.length > 0 ? transferTopicEvents : outboxEvents;

  const notifications = await Promise.all(
    eventsToQuery.map(async (evt) => {
      const res = await getNotificationLogs(evt.id);
      return {
        eventId: evt.id,
        topic: evt.topic,
        eventType: evt.eventType,
        logs: res.data ?? [],
        error: res.ok ? null : (res.problem?.detail ?? `HTTP ${res.status}`),
      };
    }),
  );

  const traceId =
    outboxEvents.find((e) => Boolean(e.traceId))?.traceId ??
    extractAuditTraceId(audit.data?.records) ??
    null;

  return {
    transferId: trimmed,
    traceId,
    payment,
    core,
    notifications,
    audit,
    fetchedAt: new Date().toISOString(),
  };
}

function extractAuditTraceId(
  records?: Array<{ record: Record<string, unknown> | null }>,
): string | null {
  if (!records) return null;
  for (const item of records) {
    const val = item.record?.traceId;
    if (typeof val === 'string' && val.length > 0) {
      return val;
    }
  }
  return null;
}
