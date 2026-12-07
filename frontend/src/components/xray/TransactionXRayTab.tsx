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
    <div className="space-y-6">
      {/* Lookup Bar */}
      <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <form onSubmit={handleSubmit} className="flex flex-wrap items-center gap-3">
          <div className="relative min-w-[280px] flex-1">
            <Search
              className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400"
              strokeWidth={1.75}
            />
            <input
              type="text"
              value={queryId}
              onChange={(e) => setQueryId(e.target.value)}
              placeholder="Paste a 26-character transferId (ULID) to trace across all 4 services..."
              className="h-10 w-full rounded-lg border border-slate-200 bg-white pl-10 pr-3.5 font-mono text-xs text-slate-900 placeholder:font-sans placeholder:text-slate-400"
            />
          </div>

          <button
            type="submit"
            disabled={loading || !queryId.trim()}
            className="inline-flex h-10 items-center gap-2 rounded-lg bg-[#2563EB] px-4 text-sm font-medium text-white shadow-sm transition-colors duration-150 hover:bg-blue-700 active:scale-[0.99] disabled:opacity-50"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} strokeWidth={1.75} />
            <span>{loading ? 'Inspecting...' : 'Inspect Transfer'}</span>
          </button>

          <button
            type="button"
            onClick={() => setAutoRefresh((v) => !v)}
            className={`inline-flex h-10 items-center gap-1.5 rounded-lg border px-3.5 text-xs font-medium transition-colors duration-150 ${
              autoRefresh
                ? 'border-emerald-200 bg-[#ECFDF5] text-[#059669]'
                : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50'
            }`}
          >
            <Activity className="h-3.5 w-3.5" strokeWidth={1.75} />
            <span>Auto-refresh (2s): {autoRefresh ? 'ON' : 'OFF'}</span>
          </button>

          <button
            type="button"
            onClick={() => void loadRecent()}
            className="inline-flex h-10 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3.5 text-xs font-medium text-slate-600 hover:bg-slate-50"
          >
            <span>Refresh Recent</span>
          </button>
        </form>

        {/* Recent Transfers Quick-Picker */}
        {(recentTransfers.length > 0 || extraSessionIds.length > 0) && (
          <div className="mt-4 flex flex-wrap items-center gap-2 border-t border-slate-100 pt-3.5">
            <span className="text-xs font-medium text-slate-500">Recent transfers:</span>
            {extraSessionIds.map((id) => (
              <button
                key={id}
                type="button"
                onClick={() => {
                  setQueryId(id);
                  void inspect(id);
                }}
                className={`rounded-lg border px-2.5 py-1 font-mono text-xs transition-colors duration-150 ${
                  queryId === id
                    ? 'border-[#2563EB] bg-blue-50 font-medium text-[#2563EB]'
                    : 'border-slate-200 bg-slate-50 text-slate-600 hover:border-slate-300 hover:bg-white'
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
                className={`inline-flex items-center gap-2 rounded-lg border px-2.5 py-1 font-mono text-xs transition-colors duration-150 ${
                  queryId === t.transferId
                    ? 'border-[#2563EB] bg-blue-50 font-medium text-[#2563EB]'
                    : 'border-slate-200 bg-slate-50 text-slate-600 hover:border-slate-300 hover:bg-white'
                }`}
              >
                <span
                  className={`h-1.5 w-1.5 rounded-full ${
                    t.status === 'SUCCESS'
                      ? 'bg-emerald-500'
                      : t.status === 'PENDING_VERIFY'
                        ? 'bg-amber-500'
                        : t.status === 'FAILED'
                          ? 'bg-red-500'
                          : 'bg-slate-400'
                  }`}
                />
                <span>
                  {t.transferId.slice(0, 6)}...{t.transferId.slice(-4)}
                </span>
                <span className="tabular-nums text-slate-400">{formatVnd(t.amount)}</span>
              </button>
            ))}
          </div>
        )}
      </section>

      {!xray && (
        <div className="rounded-xl border border-slate-200 bg-white px-6 py-14 text-center shadow-sm">
          <div className="mx-auto flex max-w-md flex-col items-center gap-2.5">
            <div className="flex h-12 w-12 items-center justify-center rounded-full bg-blue-50 text-[#2563EB]">
              <ScanSearch className="h-6 w-6" strokeWidth={1.5} />
            </div>
            <h3 className="text-base font-semibold text-slate-900">End-to-End Transaction X-Ray</h3>
            <p className="text-sm text-slate-500">
              Select a recent transfer above or paste any <span className="font-mono text-slate-700">transferId</span> to trace its lifecycle across Payment, Core ESB, Outbox, Notification, and Audit WORM.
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
              <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
                <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-6">
                  <div>
                    <div className="text-xs text-slate-500">Status</div>
                    <div className="mt-1.5">
                      <StatusBadge status={transfer.status} />
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-slate-500">Transfer ID</div>
                    <div className="mt-1.5">
                      <CopyableId value={transfer.transferId} label="transferId" />
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-slate-500">Trace ID</div>
                    <div className="mt-1.5">
                      <CopyableId value={xray.traceId} label="traceId" />
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-slate-500">Core Txn ID</div>
                    <div className="mt-1.5">
                      <CopyableId
                        value={transfer.coreTxnId ?? coreEntry?.coreTxnId}
                        label="coreTxnId"
                      />
                    </div>
                  </div>
                  <div>
                    <div className="text-xs text-slate-500">Route & Amount</div>
                    <div className="mt-1.5 font-mono text-sm font-semibold tabular-nums text-slate-900">
                      {formatVnd(transfer.amount)}
                    </div>
                    <div className="font-mono text-xs text-slate-500">
                      {maskAccount(transfer.fromAccount)} → {maskAccount(transfer.toAccount)}
                    </div>
                  </div>
                  <div className="text-right">
                    <div className="text-xs text-slate-500">Total Elapsed</div>
                    <div className="mt-1.5 font-mono text-base font-semibold tabular-nums text-slate-900">
                      {formatMs(elapsedMs)}
                    </div>
                    <div className="font-mono text-xs tabular-nums text-slate-400">
                      Fetch {formatMs(xray.payment.durationMs)}
                    </div>
                  </div>
                </div>
              </section>
            )
          )}

          {/* 6-Stage Timeline Grid */}
          <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            {/* Stage 1: TX1 — Transfer & Idempotency */}
            <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
              <div className="flex items-center justify-between border-b border-slate-100 pb-3.5">
                <div className="flex items-center gap-2.5">
                  <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
                    <Database className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-slate-900">
                    1. Initiation & Idempotency (TX1)
                  </h3>
                </div>
                {idempotency ? (
                  <StatusBadge status={idempotency.status} />
                ) : (
                  <StatusBadge status="UNKNOWN" forceTone="slate" />
                )}
              </div>
              <dl className="mt-4 grid grid-cols-2 gap-4 text-xs">
                <div>
                  <dt className="text-slate-500">Created At</dt>
                  <dd className="mt-1 font-mono tabular-nums text-slate-800">
                    {formatDateTime(transfer?.createdAt)}
                  </dd>
                </div>
                <div>
                  <dt className="text-slate-500">Cached HTTP Code</dt>
                  <dd className="mt-1 font-mono font-medium tabular-nums text-slate-800">
                    {idempotency?.responseCode ?? '—'}
                  </dd>
                </div>
                <div>
                  <dt className="text-slate-500">Idempotency Updated</dt>
                  <dd className="mt-1 font-mono tabular-nums text-slate-600">
                    {formatDateTime(idempotency?.updatedAt)}
                  </dd>
                </div>
                <div>
                  <dt className="text-slate-500">Fee</dt>
                  <dd className="mt-1 font-mono tabular-nums text-slate-700">
                    {formatVnd(transfer?.fee)}
                  </dd>
                </div>
              </dl>
            </section>

            {/* Stage 2: ESB Call — Mock Core Ledger */}
            <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
              <div className="flex items-center justify-between border-b border-slate-100 pb-3.5">
                <div className="flex items-center gap-2.5">
                  <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
                    <Server className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-slate-900">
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
                <dl className="mt-4 grid grid-cols-2 gap-4 text-xs">
                  <div>
                    <dt className="text-slate-500">Core Txn ID</dt>
                    <dd className="mt-1">
                      <CopyableId value={coreEntry.coreTxnId} label="coreTxnId" />
                    </dd>
                  </div>
                  <div>
                    <dt className="text-slate-500">Processed At</dt>
                    <dd className="mt-1 font-mono tabular-nums text-slate-800">
                      {formatDateTime(coreEntry.processedAt)}
                    </dd>
                  </div>
                  <div>
                    <dt className="text-slate-500">External Reference</dt>
                    <dd className="mt-1">
                      <CopyableId value={coreEntry.externalRef} label="externalRef" />
                    </dd>
                  </div>
                  <div>
                    <dt className="text-slate-500">Settled Amount</dt>
                    <dd className="mt-1 font-mono font-semibold tabular-nums text-slate-900">
                      {formatVnd(coreEntry.amount)}
                    </dd>
                  </div>
                </dl>
              ) : (
                <p className="mt-4 text-xs leading-relaxed text-slate-500">
                  {xray.core.status === 404
                    ? 'No ledger entry recorded in Core Banking (HTTP 404 — zero debit occurred).'
                    : xray.core.problem?.detail ?? 'Core inquiry unavailable.'}
                </p>
              )}
            </section>

            {/* Stage 3: TX2 / Reconciler — Finalization */}
            <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
              <div className="flex items-center justify-between border-b border-slate-100 pb-3.5">
                <div className="flex items-center gap-2.5">
                  <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
                    <GitBranch className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-slate-900">
                    3. Finalization & Reconciler (TX2)
                  </h3>
                </div>
                {transfer && <StatusBadge status={transfer.status} />}
              </div>
              <dl className="mt-4 grid grid-cols-2 gap-4 text-xs">
                <div>
                  <dt className="text-slate-500">Reconciler Attempts</dt>
                  <dd className="mt-1 font-mono font-medium tabular-nums text-slate-800">
                    {transfer?.checkAttempts ?? 0}
                  </dd>
                </div>
                <div>
                  <dt className="text-slate-500">Failure Code</dt>
                  <dd className="mt-1 font-mono text-slate-700">{transfer?.failCode ?? '—'}</dd>
                </div>
                <div>
                  <dt className="text-slate-500">Finalized At</dt>
                  <dd className="mt-1 font-mono tabular-nums text-slate-800">
                    {formatDateTime(transfer?.updatedAt)}
                  </dd>
                </div>
                <div>
                  <dt className="text-slate-500">TX1 → Final Elapsed</dt>
                  <dd className="mt-1 font-mono font-semibold tabular-nums text-slate-900">
                    {formatMs(elapsedMs)}
                  </dd>
                </div>
              </dl>
            </section>

            {/* Stage 4: Outbox Relay */}
            <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
              <div className="flex items-center justify-between border-b border-slate-100 pb-3.5">
                <div className="flex items-center gap-2.5">
                  <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
                    <FileCheck2 className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-slate-900">
                    4. Transactional Outbox Relay
                  </h3>
                </div>
                <span className="rounded-full bg-slate-100 px-2.5 py-0.5 font-mono text-xs tabular-nums text-slate-600">
                  {outboxEvents.length} event(s)
                </span>
              </div>
              <div className="mt-3 overflow-x-auto">
                <table className="w-full border-collapse text-left text-xs">
                  <thead>
                    <tr className="border-b border-slate-100 text-slate-500">
                      <th className="py-2 pr-2 font-medium">Event ID</th>
                      <th className="py-2 pr-2 font-medium">Topic</th>
                      <th className="py-2 pr-2 font-medium">Type</th>
                      <th className="py-2 font-medium">Status</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {outboxEvents.length === 0 ? (
                      <tr>
                        <td colSpan={4} className="py-4 text-center text-slate-400">
                          No outbox events recorded yet.
                        </td>
                      </tr>
                    ) : (
                      outboxEvents.map((evt) => (
                        <tr key={evt.id}>
                          <td className="py-2 pr-2">
                            <CopyableId value={evt.id} label="eventId" />
                          </td>
                          <td className="py-2 pr-2 font-mono text-slate-600">{evt.topic}</td>
                          <td className="py-2 pr-2 font-mono text-slate-700">{evt.eventType}</td>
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

            {/* Stage 5: Notification Delivery */}
            <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
              <div className="flex items-center justify-between border-b border-slate-100 pb-3.5">
                <div className="flex items-center gap-2.5">
                  <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
                    <Mail className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-slate-900">
                    5. Notification Delivery
                  </h3>
                </div>
                <span className="rounded-full bg-slate-100 px-2.5 py-0.5 font-mono text-xs tabular-nums text-slate-600">
                  {xray.notifications.reduce((acc, g) => acc + g.logs.length, 0)} log(s)
                </span>
              </div>
              <div className="mt-3 space-y-3">
                {xray.notifications.length === 0 ||
                xray.notifications.every((n) => n.logs.length === 0 && !n.error) ? (
                  <p className="py-4 text-center text-xs text-slate-400">
                    No notification delivery logs recorded for this transfer yet.
                  </p>
                ) : (
                  xray.notifications.map((group) => (
                    <div key={group.eventId} className="space-y-1.5">
                      <div className="flex items-center gap-2 text-xs text-slate-500">
                        <span className="font-mono font-medium text-slate-700">
                          {group.eventType}
                        </span>
                        <CopyableId value={group.eventId} label="eventId" />
                      </div>
                      {group.error && <p className="text-xs text-[#DC2626]">{group.error}</p>}
                      {group.logs.length > 0 && (
                        <table className="w-full border-collapse text-left text-xs">
                          <tbody className="divide-y divide-slate-100">
                            {group.logs.map((log, idx) => (
                              <tr key={`${log.eventId}-${log.channel}-${idx}`}>
                                <td className="py-1.5 pr-2 font-mono text-slate-700">
                                  {log.channel}
                                </td>
                                <td className="py-1.5 pr-2">
                                  <StatusBadge status={log.status} />
                                </td>
                                <td className="py-1.5 pr-2 text-right font-mono tabular-nums text-slate-500">
                                  {log.attempts}x
                                </td>
                                <td className="py-1.5 text-right font-mono tabular-nums text-slate-500">
                                  {formatDateTime(log.sentAt)}
                                </td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      )}
                    </div>
                  ))
                )}
              </div>
            </section>

            {/* Stage 6: Audit WORM Hash Chain */}
            <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
              <div className="flex items-center justify-between border-b border-slate-100 pb-3.5">
                <div className="flex items-center gap-2.5">
                  <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
                    <ShieldCheck className="h-4 w-4" strokeWidth={1.75} />
                  </div>
                  <h3 className="text-sm font-semibold text-slate-900">
                    6. Immutable Audit Trail (WORM)
                  </h3>
                </div>
                <span className="rounded-full bg-slate-100 px-2.5 py-0.5 font-mono text-xs tabular-nums text-slate-600">
                  {auditRecords.length} record(s)
                </span>
              </div>

              {!xray.audit.ok ? (
                <div className="mt-3">
                  <ProblemBanner problem={xray.audit.problem} status={xray.audit.status} />
                </div>
              ) : auditRecords.length === 0 ? (
                <p className="mt-3 py-4 text-center text-xs text-slate-400">
                  No immutable audit records flushed to MinIO WORM for this transfer yet.
                </p>
              ) : (
                <div className="mt-3 space-y-2.5">
                  {auditRecords.map((rec) => (
                    <div
                      key={`${rec.partition}-${rec.offset}`}
                      className="space-y-1.5 rounded-lg border border-slate-200 bg-slate-50/70 p-3 text-xs"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2 font-mono">
                        <span className="font-medium text-slate-700">
                          Partition {rec.partition} · Offset {rec.offset}
                        </span>
                        <span className="truncate text-slate-400" title={rec.objectKey}>
                          {rec.objectKey}
                        </span>
                      </div>
                      <div className="flex flex-wrap items-center gap-2 text-slate-500">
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
          </div>
        </>
      )}
    </div>
  );
}
