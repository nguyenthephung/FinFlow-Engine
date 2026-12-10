import { ArrowRight, CheckCircle2, Play, RefreshCw, Send, Wrench } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import {
  listManualReview,
  resolveManualReview,
  triggerOutboxRelayOnce,
  triggerReconcilerRunOnce,
} from '../../lib/api/paymentApi';
import { formatDateTime, formatVnd, maskAccount } from '../../lib/format';
import type {
  ManualReviewItemResponse,
  OutboxRelayRunSummary,
  ProblemDetail,
  ReconcilerRunSummary,
} from '../../types/api';
import { CopyableId } from '../shared/CopyableId';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

interface RecoveryOpsPanelProps {
  onInspectXRay: (transferId: string) => void;
}

export function RecoveryOpsPanel({ onInspectXRay }: RecoveryOpsPanelProps) {
  const [reconcilerSummary, setReconcilerSummary] = useState<ReconcilerRunSummary | null>(null);
  const [outboxSummary, setOutboxSummary] = useState<OutboxRelayRunSummary | null>(null);
  const [runningReconciler, setRunningReconciler] = useState(false);
  const [runningOutbox, setRunningOutbox] = useState(false);

  const [manualItems, setManualItems] = useState<ManualReviewItemResponse[]>([]);
  const [loadingManual, setLoadingManual] = useState(false);
  const [operatorId, setOperatorId] = useState('ops-sre-01');
  const [resolveTxnMap, setResolveTxnMap] = useState<Record<string, string>>({});
  const [resolveReasonMap, setResolveReasonMap] = useState<Record<string, string>>({});
  const [problem, setProblem] = useState<ProblemDetail | null>(null);

  const loadManualReview = useCallback(async () => {
    setLoadingManual(true);
    const res = await listManualReview(0, 20);
    if (res.ok && res.data) {
      setManualItems(res.data.items);
    } else if (res.problem) {
      setProblem(res.problem);
    }
    setLoadingManual(false);
  }, []);

  useEffect(() => {
    void loadManualReview();
  }, [loadManualReview]);

  const handleRunReconciler = async () => {
    setRunningReconciler(true);
    setProblem(null);
    const res = await triggerReconcilerRunOnce(operatorId);
    if (res.ok && res.data) {
      setReconcilerSummary(res.data);
      await loadManualReview();
    } else {
      setProblem(res.problem);
    }
    setRunningReconciler(false);
  };

  const handleRelayOutbox = async () => {
    setRunningOutbox(true);
    setProblem(null);
    const res = await triggerOutboxRelayOnce();
    if (res.ok && res.data) {
      setOutboxSummary(res.data);
    } else {
      setProblem(res.problem);
    }
    setRunningOutbox(false);
  };

  const handleResolveManual = async (transferId: string, resolution: 'SUCCESS' | 'FAILED') => {
    setProblem(null);
    const reason =
      resolveReasonMap[transferId]?.trim() ||
      (resolution === 'SUCCESS'
        ? 'Verified posted in core ledger'
        : 'Confirmed absent in core ledger');
    const coreTxnId = resolveTxnMap[transferId]?.trim() || undefined;

    const res = await resolveManualReview(transferId, operatorId, {
      resolution,
      coreTxnId: resolution === 'SUCCESS' ? coreTxnId : undefined,
      reason,
    });
    if (res.ok) {
      await loadManualReview();
    } else {
      setProblem(res.problem);
    }
  };

  return (
    <section className="rounded-xl border border-zinc-800/90 bg-[#111115]">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-zinc-800/80 px-4 py-3.5 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-zinc-300">
            <Wrench className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <h2 className="text-sm font-semibold text-zinc-100">Recovery & Manual Operations</h2>
            <p className="text-xs text-zinc-400">
              Trigger Reconciler recovery, relay Outbox events, or resolve escalated transfers
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <label htmlFor="ops-operator-id" className="text-xs font-medium text-zinc-400">
            Operator ID
          </label>
          <input
            id="ops-operator-id"
            type="text"
            value={operatorId}
            onChange={(e) => setOperatorId(e.target.value)}
            className="h-9 w-32 rounded-lg border border-zinc-800 bg-zinc-950 px-3 font-mono text-xs text-zinc-100"
          />
        </div>
      </div>

      <div className="space-y-5 p-4 sm:space-y-6 sm:p-5">
        {problem && <ProblemBanner problem={problem} onDismiss={() => setProblem(null)} />}

        {/* Trigger Controls Row */}
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          {/* Reconciler Run-Once */}
          <div className="space-y-3 rounded-xl border border-zinc-800 bg-zinc-950/60 p-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <div className="text-sm font-semibold text-zinc-100">Pending Transfer Reconciler</div>
                <div className="text-xs text-zinc-400">
                  Inquires Core ledger for PENDING_VERIFY transfers
                </div>
              </div>
              <button
                type="button"
                disabled={runningReconciler}
                onClick={() => void handleRunReconciler()}
                className="inline-flex h-9 w-full items-center justify-center gap-1.5 rounded-lg bg-emerald-500 px-4 text-xs font-semibold text-zinc-950 transition-colors duration-150 hover:bg-emerald-400 active:scale-[0.99] disabled:opacity-50 sm:w-auto"
              >
                <Play className="h-3.5 w-3.5" strokeWidth={2} />
                <span>{runningReconciler ? 'Running...' : 'Trigger Reconciler Run-Once'}</span>
              </button>
            </div>

            {reconcilerSummary && (
              <div className="grid grid-cols-2 gap-2 pt-1 font-mono text-xs tabular-nums sm:grid-cols-3 md:grid-cols-6">
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 py-2">
                  <div className="text-[11px] text-zinc-500">claimed</div>
                  <div className="font-semibold text-zinc-100">{reconcilerSummary.claimed}</div>
                </div>
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 py-2">
                  <div className="text-[11px] text-zinc-500">success</div>
                  <div className="font-semibold text-emerald-400">
                    {reconcilerSummary.resolvedSuccess}
                  </div>
                </div>
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 py-2">
                  <div className="text-[11px] text-zinc-500">failed</div>
                  <div className="font-semibold text-red-400">
                    {reconcilerSummary.resolvedFailed}
                  </div>
                </div>
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 py-2">
                  <div className="text-[11px] text-zinc-500">resched</div>
                  <div className="font-semibold text-amber-400">
                    {reconcilerSummary.rescheduled}
                  </div>
                </div>
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 py-2">
                  <div className="text-[11px] text-zinc-500">manual</div>
                  <div className="font-semibold text-violet-300">
                    {reconcilerSummary.escalatedManualReview}
                  </div>
                </div>
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 py-2">
                  <div className="text-[11px] text-zinc-500">skipped</div>
                  <div className="font-semibold text-zinc-400">
                    {reconcilerSummary.skippedConcurrent}
                  </div>
                </div>
              </div>
            )}
          </div>

          {/* Outbox Relay Once */}
          <div className="space-y-3 rounded-xl border border-zinc-800 bg-zinc-950/60 p-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <div className="text-sm font-semibold text-zinc-100">Transactional Outbox Relay</div>
                <div className="text-xs text-zinc-400">
                  Publishes queued transfer & audit events to Kafka
                </div>
              </div>
              <button
                type="button"
                disabled={runningOutbox}
                onClick={() => void handleRelayOutbox()}
                className="inline-flex h-9 w-full items-center justify-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-900 px-4 text-xs font-medium text-zinc-200 transition-colors duration-150 hover:border-zinc-700 hover:bg-zinc-800 active:scale-[0.99] disabled:opacity-50 sm:w-auto"
              >
                <Send className="h-3.5 w-3.5 text-sky-400" strokeWidth={1.75} />
                <span>{runningOutbox ? 'Relaying...' : 'Relay Outbox Once'}</span>
              </button>
            </div>

            {outboxSummary && (
              <div className="grid grid-cols-3 gap-2 pt-1 font-mono text-xs tabular-nums">
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-3 py-2">
                  <div className="text-[11px] text-zinc-500">claimed</div>
                  <div className="font-semibold text-zinc-100">{outboxSummary.claimed}</div>
                </div>
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-3 py-2">
                  <div className="text-[11px] text-zinc-500">sent</div>
                  <div className="font-semibold text-emerald-400">{outboxSummary.sent}</div>
                </div>
                <div className="rounded-lg border border-zinc-800 bg-zinc-900 px-3 py-2">
                  <div className="text-[11px] text-zinc-500">failed</div>
                  <div
                    className={`font-semibold ${
                      outboxSummary.failed > 0 ? 'text-red-400' : 'text-zinc-400'
                    }`}
                  >
                    {outboxSummary.failed}
                  </div>
                </div>
              </div>
            )}
          </div>
        </div>

        {/* Manual Review Escalation Queue */}
        <div className="overflow-hidden rounded-xl border border-zinc-800">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 bg-zinc-950/60 px-4 py-3 sm:px-5">
            <div className="flex items-center gap-2">
              <span className="text-xs font-semibold text-zinc-200">
                Manual Review Escalation Queue
              </span>
              <span className="rounded border border-zinc-800 bg-zinc-900 px-2 py-0.5 font-mono text-[11px] tabular-nums text-zinc-400">
                {manualItems.length} item(s)
              </span>
            </div>
            <button
              type="button"
              onClick={() => void loadManualReview()}
              disabled={loadingManual}
              className="inline-flex h-7 items-center gap-1.5 rounded border border-zinc-800 bg-zinc-900 px-2.5 text-xs font-medium text-zinc-300 hover:border-zinc-700 hover:text-zinc-100"
            >
              <RefreshCw
                className={`h-3 w-3 ${loadingManual ? 'animate-spin' : ''}`}
                strokeWidth={1.75}
              />
              <span>Refresh</span>
            </button>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full border-collapse text-left text-xs whitespace-nowrap">
              <thead>
                <tr className="border-b border-zinc-800/80 text-zinc-400">
                  <th className="px-4 py-2.5 font-medium sm:px-5">Transfer</th>
                  <th className="px-4 py-2.5 font-medium">Route</th>
                  <th className="px-4 py-2.5 text-right font-medium">Amount</th>
                  <th className="px-4 py-2.5 text-right font-medium">Attempts</th>
                  <th className="px-4 py-2.5 font-medium">Updated</th>
                  <th className="px-4 py-2.5 font-medium sm:px-5">Operator Resolution</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-zinc-800/70">
                {manualItems.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-6 py-8 text-center">
                      <div className="mx-auto flex max-w-xs flex-col items-center gap-1.5">
                        <div className="flex h-9 w-9 items-center justify-center rounded-full border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
                          <CheckCircle2 className="h-4 w-4" strokeWidth={1.75} />
                        </div>
                        <p className="text-sm font-medium text-zinc-200">Queue is clear</p>
                        <p className="text-xs text-zinc-500">
                          No transfers currently require manual operator intervention.
                        </p>
                      </div>
                    </td>
                  </tr>
                ) : (
                  manualItems.map((item) => (
                    <tr key={item.transferId} className="hover:bg-zinc-900/60">
                      <td className="px-5 py-3">
                        <div className="flex items-center gap-2">
                          <StatusBadge status={item.status} />
                          <CopyableId value={item.transferId} label="transferId" />
                          <button
                            type="button"
                            onClick={() => onInspectXRay(item.transferId)}
                            className="inline-flex items-center gap-0.5 font-medium text-emerald-400 hover:underline"
                          >
                            <span>X-Ray</span>
                            <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
                          </button>
                        </div>
                      </td>
                      <td className="px-4 py-3 font-mono text-zinc-300">
                        {maskAccount(item.fromAccount)} → {maskAccount(item.toAccount)}
                      </td>
                      <td className="px-4 py-3 text-right font-mono font-semibold tabular-nums text-zinc-100">
                        {formatVnd(item.amount)}
                      </td>
                      <td className="px-4 py-3 text-right font-mono tabular-nums text-zinc-400">
                        {item.checkAttempts}
                      </td>
                      <td className="px-4 py-3 font-mono tabular-nums text-zinc-400">
                        {formatDateTime(item.updatedAt)}
                      </td>
                      <td className="px-5 py-3">
                        <div className="flex flex-wrap items-center gap-2">
                          <input
                            type="text"
                            placeholder="coreTxnId (for SUCCESS)"
                            value={resolveTxnMap[item.transferId] ?? ''}
                            onChange={(e) =>
                              setResolveTxnMap((m) => ({ ...m, [item.transferId]: e.target.value }))
                            }
                            className="h-8 w-40 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 font-mono text-xs text-zinc-100"
                          />
                          <input
                            type="text"
                            placeholder="Resolution reason"
                            value={resolveReasonMap[item.transferId] ?? ''}
                            onChange={(e) =>
                              setResolveReasonMap((m) => ({
                                ...m,
                                [item.transferId]: e.target.value,
                              }))
                            }
                            className="h-8 w-40 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 text-xs text-zinc-100"
                          />
                          <button
                            type="button"
                            onClick={() => void handleResolveManual(item.transferId, 'SUCCESS')}
                            className="h-8 rounded border border-emerald-500/35 bg-emerald-500/12 px-2.5 text-xs font-medium text-emerald-300 hover:bg-emerald-500/20"
                          >
                            Resolve SUCCESS
                          </button>
                          <button
                            type="button"
                            onClick={() => void handleResolveManual(item.transferId, 'FAILED')}
                            className="h-8 rounded border border-red-500/35 bg-red-500/12 px-2.5 text-xs font-medium text-red-300 hover:bg-red-500/20"
                          >
                            Resolve FAILED
                          </button>
                        </div>
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </section>
  );
}
