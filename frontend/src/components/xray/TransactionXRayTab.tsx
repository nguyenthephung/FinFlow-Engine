import {
  Activity,
  Database,
  FileCheck2,
  GitBranch,
  Mail,
  RefreshCw,
  ScanSearch,
  Search,
  Server,
  ShieldCheck,
} from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { listRecentTransfers } from '../../lib/api/paymentApi';
import { fetchAggregatedXRay } from '../../lib/api/xrayAggregator';
import {
  diffMs,
  formatDateTime,
  formatMs,
  formatVnd,
  maskAccount,
} from '../../lib/format';
import type { AggregatedXRay, TransferResponse } from '../../types/api';
import { ScrollReveal } from '../motion/ScrollReveal';
import { CopyableId } from '../shared/CopyableId';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

interface TransactionXRayTabProps {
  initialTransferId: string;
  sessionTransferIds: string[];
}

export function TransactionXRayTab({
  initialTransferId,
  sessionTransferIds,
}: TransactionXRayTabProps) {
  const [queryId, setQueryId] = useState(initialTransferId);
  const [xray, setXray] = useState<AggregatedXRay | null>(null);
  const [loading, setLoading] = useState(false);
  const [autoRefresh, setAutoRefresh] = useState(false);
  const [recentTransfers, setRecentTransfers] = useState<TransferResponse[]>([]);

  const loadRecent = useCallback(async () => {
    const res = await listRecentTransfers(0, 15);
    if (res.ok && res.data) {
      setRecentTransfers(res.data.items);
    }
  }, []);

  const inspect = useCallback(async (targetId: string) => {
    const trimmed = targetId.trim();
    if (!trimmed) return;
    setLoading(true);
    const data = await fetchAggregatedXRay(trimmed);
    setXray(data);
    setLoading(false);
  }, []);

  useEffect(() => {
    void loadRecent();
  }, [loadRecent]);

  useEffect(() => {
    if (initialTransferId) {
      setQueryId(initialTransferId);
      void inspect(initialTransferId);
    }
  }, [initialTransferId, inspect]);

  useEffect(() => {
    if (!autoRefresh || !queryId.trim()) return;
    const id = window.setInterval(() => {
      void inspect(queryId);
    }, 2000);
    return () => window.clearInterval(id);
  }, [autoRefresh, queryId, inspect]);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    void inspect(queryId);
  };

  const transfer = xray?.payment.data?.transfer ?? null;
  const idempotency = xray?.payment.data?.idempotency ?? null;
  const outboxEvents = xray?.payment.data?.outboxEvents ?? [];
  const coreEntry = xray?.core.data ?? null;
  const auditRecords = xray?.audit.data?.records ?? [];
  const elapsedMs = transfer ? diffMs(transfer.createdAt, transfer.updatedAt) : null;

  const recentIds = new Set(recentTransfers.map((t) => t.transferId));
  const extraSessionIds = sessionTransferIds.filter((id) => !recentIds.has(id));

  return (
    <div className="space-y-4 sm:space-y-6">
      {/* Lookup Bar */}
      <section className="rounded-xl border border-[#2b283b] bg-[#181622] p-4 sm:p-5">
        <form onSubmit={handleSubmit} className="flex flex-wrap items-center gap-2.5 sm:gap-3">
          <div className="relative w-full min-w-0 sm:min-w-[260px] sm:flex-1">
            <Search
              className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-zinc-500"
              strokeWidth={1.75}
            />
            <input
              type="text"
              value={queryId}
              onChange={(e) => setQueryId(e.target.value)}
              placeholder="Paste a 26-character transferId (ULID) to trace across all 4 services..."
              className="h-10 w-full rounded-lg border border-[#2b283b] bg-[#13111c] pl-10 pr-3.5 font-mono text-xs text-zinc-100 placeholder:font-sans placeholder:text-zinc-500"
            />
          </div>

          <button
            type="submit"
            disabled={loading || !queryId.trim()}
            className="inline-flex h-10 w-full items-center justify-center gap-2 rounded-lg bg-[#7c3aed] px-4 text-sm font-medium text-white transition-colors duration-150 hover:bg-[#6d28d9] active:scale-[0.99] disabled:opacity-50 sm:w-auto"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} strokeWidth={2} />
            <span>{loading ? 'Inspecting...' : 'Inspect Transfer'}</span>
          </button>

          <button
            type="button"
            onClick={() => setAutoRefresh((v) => !v)}
            className={`inline-flex h-10 flex-1 items-center justify-center gap-1.5 rounded-lg border px-3.5 text-xs font-medium transition-colors duration-150 sm:flex-none ${
              autoRefresh
                ? 'border-emerald-500/35 bg-emerald-500/12 text-emerald-400'
                : 'border-zinc-800 bg-zinc-900 text-zinc-300 hover:border-zinc-700'
            }`}
          >
            <Activity className="h-3.5 w-3.5" strokeWidth={1.75} />
            <span>Auto-refresh (2s): {autoRefresh ? 'ON' : 'OFF'}</span>
          </button>

          <button
            type="button"
            onClick={() => void loadRecent()}
            className="inline-flex h-10 flex-1 items-center justify-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-900 px-3.5 text-xs font-medium text-zinc-300 hover:border-zinc-700 sm:flex-none"
          >
            <span>Refresh Recent</span>
          </button>
        </form>

        {/* Recent Transfers Quick-Picker */}
        {(recentTransfers.length > 0 || extraSessionIds.length > 0) && (
          <div className="mt-4 flex flex-wrap items-center gap-2 border-t border-zinc-800/80 pt-3.5">
            <span className="text-xs font-medium text-zinc-400">Recent transfers:</span>
            {extraSessionIds.map((id) => (
              <button
                key={id}
                type="button"
                onClick={() => {
                  setQueryId(id);
                  void inspect(id);
                }}
                className={`rounded border px-2.5 py-1 font-mono text-xs transition-colors duration-150 ${
                  queryId === id
                    ? 'border-emerald-500/40 bg-emerald-500/12 font-medium text-emerald-300'
                    : 'border-zinc-800 bg-zinc-950 text-zinc-300 hover:border-zinc-700'
                }`}
              >
                {id.slice(0, 8)}...{id.slice(-4)}
              </button>
            ))}
            {recentTransfers.slice(0, 8).map((t) => (
              <button
                key={t.transferId}
                type="button"
                onClick={() => {
                  setQueryId(t.transferId);
                  void inspect(t.transferId);
                }}
                className={`inline-flex items-center gap-2 rounded border px-2.5 py-1 font-mono text-xs transition-colors duration-150 ${
                  queryId === t.transferId
                    ? 'border-emerald-500/40 bg-emerald-500/12 font-medium text-emerald-300'
                    : 'border-zinc-800 bg-zinc-950 text-zinc-300 hover:border-zinc-700'
                }`}
              >
                <span
                  className={`h-1.5 w-1.5 rounded-full ${
                    t.status === 'SUCCESS'
                      ? 'bg-emerald-400'
                      : t.status === 'PENDING_VERIFY'
                        ? 'bg-amber-400'
                        : t.status === 'FAILED'
                          ? 'bg-red-400'
                          : 'bg-zinc-500'
                  }`}
                />
                <span>
                  {t.transferId.slice(0, 6)}...{t.transferId.slice(-4)}
                </span>
                <span className="tabular-nums text-zinc-500">{formatVnd(t.amount)}</span>
              </button>
            ))}
          </div>
        )}
      </section>

      {!xray && (
        <div className="rounded-xl border border-[#2b283b] bg-[#181622] px-6 py-14 text-center">
          <div className="mx-auto flex max-w-md flex-col items-center gap-2.5">
            <div className="flex h-12 w-12 items-center justify-center rounded-full border border-violet-500/30 bg-violet-500/15 text-violet-300">
              <ScanSearch className="h-6 w-6" strokeWidth={1.5} />
            </div>
            <h3 className="text-base font-semibold text-zinc-100">End-to-End Transaction X-Ray</h3>
            <p className="text-sm text-zinc-400">
              Select a recent transfer above or paste any <span className="font-mono text-zinc-200">transferId</span> to trace its lifecycle across Payment, Core ESB, Outbox, Notification, and Audit WORM.
            </p>
          </div>
        </div>
      )}

      {xray && (
        <>
          {/* Correlation Summary Strip */}
          {!xray.payment.ok ? (
            <ProblemBanner problem={xray.payment.problem} status={xray.payment.status} />
          ) : (
            transfer && (
              <section className="rounded-xl border border-[#2b283b] bg-[#181622] p-4 sm:p-5">
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 md:grid-cols-3 lg:grid-cols-6">
                  <div>
                    <div className="text-xs text-zinc-400">Status</div>
                    <div className="mt-1.5">
                      <StatusBadge status={transfer.status} />
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-zinc-400">Transfer ID</div>
                    <div className="mt-1.5">
                      <CopyableId value={transfer.transferId} label="transferId" />
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-zinc-400">Trace ID</div>
                    <div className="mt-1.5">
                      <CopyableId value={xray.traceId} label="traceId" />
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-zinc-400">Core Txn ID</div>
                    <div className="mt-1.5">
                      <CopyableId
                        value={transfer.coreTxnId ?? coreEntry?.coreTxnId}
                        label="coreTxnId"
                      />
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-zinc-400">Route & Amount</div>
                    <div className="mt-1.5 font-mono text-sm font-semibold tabular-nums text-zinc-100">
                      {formatVnd(transfer.amount)}
                    </div>
                    <div className="font-mono text-xs text-zinc-400">
                      {maskAccount(transfer.fromAccount)} → {maskAccount(transfer.toAccount)}
                    </div>
                  </div>
                  <div className="text-left lg:text-right">
                    <div className="text-xs text-zinc-400">Total Elapsed</div>
                    <div className="mt-1.5 font-mono text-base font-semibold tabular-nums text-emerald-400">
                      {formatMs(elapsedMs)}
                    </div>
                    <div className="font-mono text-xs tabular-nums text-zinc-500">
                      Fetch {formatMs(xray.payment.durationMs)}
                    </div>
                  </div>
                </div>
              </section>
            )
          )}

          {/* 6-Stage Timeline Grid */}
          <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            {/* Stage 1: TX1 */}
            <ScrollReveal delayMs={0}>
            <section className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4 sm:p-5">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 pb-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-emerald-400">
                    <Database className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-zinc-100">
                    1. Initiation & Idempotency (TX1)
                  </h3>
                </div>
                {idempotency ? (
                  <StatusBadge status={idempotency.status} />
                ) : (
                  <StatusBadge status="UNKNOWN" forceTone="slate" />
                )}
              </div>
              <dl className="mt-4 grid grid-cols-1 gap-3 text-xs sm:grid-cols-2 sm:gap-4">
                <div>
                  <dt className="text-zinc-500">Created At</dt>
                  <dd className="mt-1 font-mono tabular-nums text-zinc-200">
                    {formatDateTime(transfer?.createdAt)}
                  </dd>
                </div>
                <div>
                  <dt className="text-zinc-500">Cached HTTP Code</dt>
                  <dd className="mt-1 font-mono font-medium tabular-nums text-zinc-200">
                    {idempotency?.responseCode ?? '—'}
                  </dd>
                </div>
                <div>
                  <dt className="text-zinc-500">Idempotency Updated</dt>
                  <dd className="mt-1 font-mono tabular-nums text-zinc-400">
                    {formatDateTime(idempotency?.updatedAt)}
                  </dd>
                </div>
                <div>
                  <dt className="text-zinc-500">Fee</dt>
                  <dd className="mt-1 font-mono tabular-nums text-zinc-300">
                    {formatVnd(transfer?.fee)}
                  </dd>
                </div>
              </dl>
            </section>
            </ScrollReveal>

            {/* Stage 2: ESB Call */}
            <ScrollReveal delayMs={60}>
            <section className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4 sm:p-5">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 pb-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-emerald-400">
                    <Server className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-zinc-100">
                    2. Core Banking Settlement (ESB)
                  </h3>
                </div>
                {coreEntry ? (
                  <StatusBadge status={coreEntry.status} />
                ) : xray.core.status === 404 ? (
                  <StatusBadge status="NOT_DEBITED" forceTone="slate" />
                ) : (
                  <StatusBadge status={`HTTP_${xray.core.status}`} forceTone="red" />
                )}
              </div>
              {coreEntry ? (
                <dl className="mt-4 grid grid-cols-1 gap-3 text-xs sm:grid-cols-2 sm:gap-4">
                  <div>
                    <dt className="text-zinc-500">Core Txn ID</dt>
                    <dd className="mt-1">
                      <CopyableId value={coreEntry.coreTxnId} label="coreTxnId" />
                    </dd>
                  </div>
                  <div>
                    <dt className="text-zinc-500">Processed At</dt>
                    <dd className="mt-1 font-mono tabular-nums text-zinc-200">
                      {formatDateTime(coreEntry.processedAt)}
                    </dd>
                  </div>
                  <div>
                    <dt className="text-zinc-500">External Reference</dt>
                    <dd className="mt-1">
                      <CopyableId value={coreEntry.externalRef} label="externalRef" />
                    </dd>
                  </div>
                  <div>
                    <dt className="text-zinc-500">Settled Amount</dt>
                    <dd className="mt-1 font-mono font-semibold tabular-nums text-zinc-100">
                      {formatVnd(coreEntry.amount)}
                    </dd>
                  </div>
                </dl>
              ) : (
                <p className="mt-4 text-xs leading-relaxed text-zinc-400">
                  {xray.core.status === 404
                    ? 'No ledger entry recorded in Core Banking (HTTP 404 — zero debit occurred).'
                    : xray.core.problem?.detail ?? 'Core inquiry unavailable.'}
                </p>
              )}
            </section>
            </ScrollReveal>

            {/* Stage 3: TX2 / Reconciler */}
            <ScrollReveal delayMs={90}>
            <section className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4 sm:p-5">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 pb-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-emerald-400">
                    <GitBranch className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-zinc-100">
                    3. Finalization & Reconciler (TX2)
                  </h3>
                </div>
                {transfer && <StatusBadge status={transfer.status} />}
              </div>
              <dl className="mt-4 grid grid-cols-1 gap-3 text-xs sm:grid-cols-2 sm:gap-4">
                <div>
                  <dt className="text-zinc-500">Reconciler Attempts</dt>
                  <dd className="mt-1 font-mono font-medium tabular-nums text-zinc-200">
                    {transfer?.checkAttempts ?? 0}
                  </dd>
                </div>
                <div>
                  <dt className="text-zinc-500">Failure Code</dt>
                  <dd className="mt-1 font-mono text-zinc-300">{transfer?.failCode ?? '—'}</dd>
                </div>
                <div>
                  <dt className="text-zinc-500">Finalized At</dt>
                  <dd className="mt-1 font-mono tabular-nums text-zinc-200">
                    {formatDateTime(transfer?.updatedAt)}
                  </dd>
                </div>
                <div>
                  <dt className="text-zinc-500">TX1 → Final Elapsed</dt>
                  <dd className="mt-1 font-mono font-semibold tabular-nums text-zinc-100">
                    {formatMs(elapsedMs)}
                  </dd>
                </div>
              </dl>
            </section>
            </ScrollReveal>

            {/* Stage 4: Outbox Relay */}
            <ScrollReveal delayMs={120}>
            <section className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4 sm:p-5">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 pb-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-sky-400">
                    <FileCheck2 className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-zinc-100">
                    4. Transactional Outbox Relay
                  </h3>
                </div>
                <span className="rounded border border-zinc-800 bg-zinc-900 px-2 py-0.5 font-mono text-xs tabular-nums text-zinc-400">
                  {outboxEvents.length} event(s)
                </span>
              </div>
              <div className="mt-3 overflow-x-auto">
                <table className="w-full border-collapse text-left text-xs whitespace-nowrap">
                  <thead>
                    <tr className="border-b border-zinc-800/80 text-zinc-400">
                      <th className="py-2 pr-2 font-medium">Event ID</th>
                      <th className="py-2 pr-2 font-medium">Topic</th>
                      <th className="py-2 pr-2 font-medium">Type</th>
                      <th className="py-2 font-medium">Status</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-zinc-800/70">
                    {outboxEvents.length === 0 ? (
                      <tr>
                        <td colSpan={4} className="py-4 text-center text-zinc-500">
                          No outbox events recorded yet.
                        </td>
                      </tr>
                    ) : (
                      outboxEvents.map((evt) => (
                        <tr key={evt.id}>
                          <td className="py-2 pr-2">
                            <CopyableId value={evt.id} label="eventId" />
                          </td>
                          <td className="py-2 pr-2 font-mono text-zinc-400">{evt.topic}</td>
                          <td className="py-2 pr-2 font-mono text-zinc-200">{evt.eventType}</td>
                          <td className="py-2">
                            <StatusBadge status={evt.status} />
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </section>
            </ScrollReveal>

            {/* Stage 5: Notification Delivery */}
            <ScrollReveal delayMs={150}>
            <section className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4 sm:p-5">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 pb-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-sky-400">
                    <Mail className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-zinc-100">
                    5. Notification Delivery
                  </h3>
                </div>
                <span className="rounded border border-zinc-800 bg-zinc-900 px-2 py-0.5 font-mono text-xs tabular-nums text-zinc-400">
                  {xray.notifications.reduce((acc, g) => acc + g.logs.length, 0)} log(s)
                </span>
              </div>
              <div className="mt-3 space-y-3">
                {xray.notifications.length === 0 ||
                xray.notifications.every((n) => n.logs.length === 0 && !n.error) ? (
                  <p className="py-4 text-center text-xs text-zinc-500">
                    No notification delivery logs recorded for this transfer yet.
                  </p>
                ) : (
                  xray.notifications.map((group) => (
                    <div key={group.eventId} className="space-y-1.5">
                      <div className="flex flex-wrap items-center gap-2 text-xs text-zinc-400">
                        <span className="font-mono font-medium text-zinc-200">
                          {group.eventType}
                        </span>
                        <CopyableId value={group.eventId} label="eventId" />
                      </div>
                      {group.error && <p className="text-xs text-red-400">{group.error}</p>}
                      {group.logs.length > 0 && (
                        <div className="overflow-x-auto">
                          <table className="w-full border-collapse text-left text-xs whitespace-nowrap">
                          <tbody className="divide-y divide-zinc-800/70">
                            {group.logs.map((log, idx) => (
                              <tr key={`${log.eventId}-${log.channel}-${idx}`}>
                                <td className="py-1.5 pr-2 font-mono text-zinc-300">
                                  {log.channel}
                                </td>
                                <td className="py-1.5 pr-2">
                                  <StatusBadge status={log.status} />
                                </td>
                                <td className="py-1.5 pr-2 text-right font-mono tabular-nums text-zinc-400">
                                  {log.attempts}x
                                </td>
                                <td className="py-1.5 text-right font-mono tabular-nums text-zinc-400">
                                  {formatDateTime(log.sentAt)}
                                </td>
                              </tr>
                            ))}
                          </tbody>
                          </table>
                        </div>
                      )}
                    </div>
                  ))
                )}
              </div>
            </section>
            </ScrollReveal>

            {/* Stage 6: Audit WORM Hash Chain */}
            <ScrollReveal delayMs={180}>
            <section className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4 sm:p-5">
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 pb-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-sky-400">
                    <ShieldCheck className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-zinc-100">
                    6. Immutable Audit Trail (WORM)
                  </h3>
                </div>
                <span className="rounded border border-zinc-800 bg-zinc-900 px-2 py-0.5 font-mono text-xs tabular-nums text-zinc-400">
                  {auditRecords.length} record(s)
                </span>
              </div>

              {!xray.audit.ok ? (
                <div className="mt-3">
                  <ProblemBanner problem={xray.audit.problem} status={xray.audit.status} />
                </div>
              ) : auditRecords.length === 0 ? (
                <p className="mt-3 py-4 text-center text-xs text-zinc-500">
                  No immutable audit records flushed to MinIO WORM for this transfer yet.
                </p>
              ) : (
                <div className="mt-3 space-y-2.5">
                  {auditRecords.map((rec) => (
                    <div
                      key={`${rec.partition}-${rec.offset}`}
                      className="space-y-1.5 rounded-lg border border-zinc-800 bg-zinc-950/70 p-3 text-xs"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2 font-mono">
                        <span className="font-medium text-zinc-200">
                          Partition {rec.partition} · Offset {rec.offset}
                        </span>
                        <span className="truncate text-zinc-500" title={rec.objectKey}>
                          {rec.objectKey}
                        </span>
                      </div>
                      <div className="flex flex-wrap items-center gap-2 text-zinc-400">
                        <span>prevHash</span>
                        <CopyableId value={rec.prevHash} label="prevHash" head={8} tail={6} />
                        <span>SHA-256</span>
                        <CopyableId value={rec.hash} label="SHA-256 hash" head={8} tail={6} />
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </section>
            </ScrollReveal>
          </div>
        </>
      )}
    </div>
  );
}
