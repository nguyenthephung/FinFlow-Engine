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
    <section className="rounded-xl border border-zinc-800/90 bg-[#111115]">
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 px-4 py-3.5 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-sky-400">
            <Bell className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-sm font-semibold text-zinc-100">Live Notification Inbox</h2>
              {unreadCount > 0 && (
                <span className="rounded border border-emerald-500/30 bg-emerald-500/12 px-2 py-0.5 font-mono text-[11px] font-semibold tabular-nums text-emerald-300">
                  {unreadCount} unread
                </span>
              )}
            </div>
            <p className="text-xs text-zinc-400">
              Real-time STOMP stream for <span className="font-mono text-zinc-200">{userId}</span>
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <span
            className={`inline-flex items-center gap-1.5 rounded border px-2.5 py-0.5 font-mono text-[11px] font-medium ${
              socketState === 'CONNECTED'
                ? 'border-emerald-500/30 bg-emerald-500/12 text-emerald-400'
                : socketState === 'RECONNECTING'
                  ? 'border-amber-500/30 bg-amber-500/12 text-amber-400'
                  : 'border-red-500/30 bg-red-500/12 text-red-400'
            }`}
          >
            <span
              className={`h-1.5 w-1.5 rounded-full ${
                socketState === 'CONNECTED'
                  ? 'bg-emerald-400'
                  : socketState === 'RECONNECTING'
                    ? 'bg-amber-400'
                    : 'bg-red-400'
              }`}
            />
            {socketState === 'CONNECTED'
              ? 'WS LIVE'
              : socketState === 'RECONNECTING'
                ? 'RECONNECTING'
                : 'OFFLINE'}
          </span>
          <button
            type="button"
            onClick={() => void loadInbox()}
            disabled={loading}
            aria-label="Refresh notifications"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-zinc-400 transition-colors duration-150 hover:border-zinc-700 hover:text-zinc-100"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} strokeWidth={1.75} />
          </button>
        </div>
      </div>

      {error && (
        <div className="px-5 pt-4">
          <ProblemBanner problem={error} />
        </div>
      )}

      <div className="max-h-80 divide-y divide-zinc-800/70 overflow-y-auto">
        {items.length === 0 ? (
          <div className="px-6 py-10 text-center">
            <div className="mx-auto flex max-w-xs flex-col items-center gap-2">
              <div className="flex h-10 w-10 items-center justify-center rounded-full border border-zinc-800 bg-zinc-900 text-zinc-500">
                <Inbox className="h-5 w-5" strokeWidth={1.5} />
              </div>
              <p className="text-sm font-medium text-zinc-300">Inbox is empty</p>
              <p className="text-xs text-zinc-500">
                Submit a transfer on the left to watch real-time settlement notifications stream in for{' '}
                <span className="font-mono text-zinc-300">{userId}</span>.
              </p>
            </div>
          </div>
        ) : (
          items.map((item) => {
            const isUnread = !item.readAt;
            return (
              <div
                key={item.id}
                className={`space-y-2 px-4 py-3.5 text-sm transition-colors duration-150 hover:bg-zinc-900/60 sm:px-5 ${
                  isUnread ? 'bg-emerald-500/[0.04]' : ''
                }`}
              >
                <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1">
                  <div className="flex min-w-0 flex-wrap items-center gap-2">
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
                    <span className="truncate font-medium text-zinc-100">{item.title}</span>
                  </div>
                  <span className="shrink-0 font-mono text-xs tabular-nums text-zinc-500">
                    {formatTimestamp(item.createdAt)}
                  </span>
                </div>

                <p className="text-xs leading-relaxed text-zinc-400">{item.body}</p>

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
                        className="inline-flex items-center gap-0.5 text-xs font-medium text-emerald-400 hover:underline"
                      >
                        <span>X-Ray</span>
                        <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
                      </button>
                    )}
                    {isUnread && (
                      <button
                        type="button"
                        onClick={() => void handleMarkRead(item.id)}
                        className="inline-flex items-center gap-1 rounded border border-zinc-800 bg-zinc-900 px-2 py-1 text-xs font-medium text-zinc-300 transition-colors duration-150 hover:border-zinc-700 hover:text-zinc-100"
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
