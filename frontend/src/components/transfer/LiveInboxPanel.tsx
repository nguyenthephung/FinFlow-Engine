import { ArrowRight, Bell, Check, Inbox, RefreshCw } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { getInbox, markInboxItemRead } from '../../lib/api/notificationApi';
import { formatTimestamp } from '../../lib/format';
import {
  useNotificationSocket,
  type SocketConnectionState,
} from '../../lib/ws/useNotificationSocket';
import type { InboxItemResponse, ProblemDetail } from '../../types/api';
import { CopyableId } from '../shared/CopyableId';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

interface LiveInboxPanelProps {
  userId: string;
  onInspectXRay: (transferId: string) => void;
  onTelemetryChange?: (info: { socketState: SocketConnectionState; unreadCount: number }) => void;
}

export function LiveInboxPanel({
  userId,
  onInspectXRay,
  onTelemetryChange,
}: LiveInboxPanelProps) {
  const [items, setItems] = useState<InboxItemResponse[]>([]);
  const [unreadCount, setUnreadCount] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<ProblemDetail | null>(null);

  const loadInbox = useCallback(async () => {
    const trimmed = userId.trim();
    if (!trimmed) return;
    setLoading(true);
    const res = await getInbox(trimmed, { page: 0, size: 30 });
    if (res.ok && res.data) {
      setItems(res.data.items);
      setUnreadCount(res.data.unreadCount);
      setError(null);
    } else {
      setError(res.problem);
    }
    setLoading(false);
  }, [userId]);

  useEffect(() => {
    void loadInbox();
  }, [loadInbox]);

  const handleWsMessage = useCallback((incoming: InboxItemResponse) => {
    setItems((prev) => {
      if (prev.some((i) => i.eventId === incoming.eventId)) {
        return prev;
      }
      return [incoming, ...prev].slice(0, 50);
    });
    if (!incoming.readAt) {
      setUnreadCount((c) => c + 1);
    }
  }, []);

  const socketState = useNotificationSocket({
    userId,
    onMessage: handleWsMessage,
    onReconnect: () => {
      void loadInbox();
    },
  });

  useEffect(() => {
    onTelemetryChange?.({ socketState, unreadCount });
  }, [socketState, unreadCount, onTelemetryChange]);

  const handleMarkRead = async (id: string) => {
    const res = await markInboxItemRead(id, userId);
    if (res.ok && res.data) {
      setItems((prev) => prev.map((item) => (item.id === id ? res.data! : item)));
      setUnreadCount((c) => Math.max(0, c - 1));
    }
  };

  return (
    <section className="rounded-xl border border-slate-200 bg-white shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
            <Bell className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-semibold text-slate-900">Live Notification Inbox</h2>
              {unreadCount > 0 && (
                <span className="rounded-full bg-blue-50 px-2 py-0.5 font-mono text-[11px] font-semibold tabular-nums text-[#2563EB]">
                  {unreadCount} unread
                </span>
              )}
            </div>
            <p className="text-xs text-slate-500">
              Real-time STOMP stream for <span className="font-mono text-slate-700">{userId}</span>
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <span
            className={`inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-xs font-medium ${
              socketState === 'CONNECTED'
                ? 'border-emerald-200 bg-[#ECFDF5] text-[#059669]'
                : socketState === 'RECONNECTING'
                  ? 'border-amber-200 bg-[#FFFBEB] text-[#D97706]'
                  : 'border-red-200 bg-[#FEF2F2] text-[#DC2626]'
            }`}
          >
            <span
              className={`h-1.5 w-1.5 rounded-full ${
                socketState === 'CONNECTED'
                  ? 'bg-emerald-500'
                  : socketState === 'RECONNECTING'
                    ? 'bg-amber-500'
                    : 'bg-red-500'
              }`}
            />
            {socketState === 'CONNECTED'
              ? 'Live'
              : socketState === 'RECONNECTING'
                ? 'Reconnecting'
                : 'Offline'}
          </span>
          <button
            type="button"
            onClick={() => void loadInbox()}
            disabled={loading}
            aria-label="Refresh notifications"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-slate-200 bg-white text-slate-500 transition-colors duration-150 hover:bg-slate-50 hover:text-slate-700"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} strokeWidth={1.75} />
          </button>
        </div>
      </div>

      {error && (
        <div className="px-6 pt-4">
          <ProblemBanner problem={error} />
        </div>
      )}

      <div className="max-h-80 divide-y divide-slate-100 overflow-y-auto">
        {items.length === 0 ? (
          <div className="px-6 py-10 text-center">
            <div className="mx-auto flex max-w-xs flex-col items-center gap-2">
              <div className="flex h-10 w-10 items-center justify-center rounded-full bg-slate-100 text-slate-400">
                <Inbox className="h-5 w-5" strokeWidth={1.5} />
              </div>
              <p className="text-sm font-medium text-slate-700">Inbox is empty</p>
              <p className="text-xs text-slate-500">
                Submit a transfer on the left to watch real-time settlement notifications stream in for{' '}
                <span className="font-mono text-slate-700">{userId}</span>.
              </p>
            </div>
          </div>
        ) : (
          items.map((item) => {
            const isUnread = !item.readAt;
            return (
              <div
                key={item.id}
                className={`space-y-2 px-6 py-3.5 text-sm transition-colors duration-150 hover:bg-slate-50/90 ${
                  isUnread ? 'bg-blue-50/35' : ''
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex min-w-0 items-center gap-2">
                    <StatusBadge
                      status={item.eventType}
                      forceTone={
                        item.eventType.includes('FAILED') || item.eventType.includes('REJECTED')
                          ? 'red'
                          : item.eventType.includes('COMPLETED') ||
                              item.eventType.includes('APPROVED')
                            ? 'emerald'
                            : 'amber'
                      }
                    />
                    <span className="truncate font-medium text-slate-800">{item.title}</span>
                  </div>
                  <span className="shrink-0 font-mono text-xs tabular-nums text-slate-400">
                    {formatTimestamp(item.createdAt)}
                  </span>
                </div>

                <p className="text-xs leading-relaxed text-slate-600">{item.body}</p>

                <div className="flex flex-wrap items-center justify-between gap-2 pt-0.5">
                  <div className="flex flex-wrap items-center gap-1.5">
                    {item.transferId && <CopyableId value={item.transferId} label="transferId" />}
                    {item.traceId && <CopyableId value={item.traceId} label="traceId" />}
                  </div>

                  <div className="flex items-center gap-2">
                    {item.transferId && (
                      <button
                        type="button"
                        onClick={() => onInspectXRay(item.transferId)}
                        className="inline-flex items-center gap-0.5 text-xs font-medium text-[#2563EB] hover:underline"
                      >
                        <span>X-Ray</span>
                        <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
                      </button>
                    )}
                    {isUnread && (
                      <button
                        type="button"
                        onClick={() => void handleMarkRead(item.id)}
                        className="inline-flex items-center gap-1 rounded-md border border-slate-200 bg-white px-2 py-1 text-xs font-medium text-slate-600 transition-colors duration-150 hover:bg-slate-50 hover:text-slate-900"
                      >
                        <Check className="h-3 w-3" strokeWidth={1.75} />
                        <span>Mark read</span>
                      </button>
                    )}
                  </div>
                </div>
              </div>
            );
          })
        )}
      </div>
    </section>
  );
}
