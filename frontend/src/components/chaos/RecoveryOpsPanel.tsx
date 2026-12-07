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
    <section className="rounded-xl border border-slate-200 bg-white shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
            <Wrench className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div>
            <h2 className="text-sm font-semibold text-slate-900">Recovery & Manual Operations</h2>
            <p className="text-xs text-slate-500">
              Trigger Reconciler recovery, relay Outbox events, or resolve escalated transfers
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <label htmlFor="ops-operator-id" className="text-xs font-medium text-slate-500">
            Operator ID
          </label>
          <input
            id="ops-operator-id"
            type="text"
            value={operatorId}
            onChange={(e) => setOperatorId(e.target.value)}
            className="h-9 w-32 rounded-lg border border-slate-200 bg-white px-3 font-mono text-xs text-slate-800"
          />
        </div>
      </div>

      <div className="space-y-6 p-6">
        {problem && <ProblemBanner problem={problem} onDismiss={() => setProblem(null)} />}

        {/* Trigger Controls Row */}
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          {/* Reconciler Run-Once */}
          <div className="space-y-3 rounded-xl border border-slate-200 bg-slate-50/70 p-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <div className="text-sm font-semibold text-slate-900">Pending Transfer Reconciler</div>
                <div className="text-xs text-slate-500">
                  Inquires Core ledger for PENDING_VERIFY transfers
                </div>
              </div>
              <button
                type="button"
                disabled={runningReconciler}
                onClick={() => void handleRunReconciler()}
                className="inline-flex h-9 items-center gap-1.5 rounded-lg bg-[#2563EB] px-4 text-xs font-medium text-white shadow-sm transition-colors duration-150 hover:bg-blue-700 active:scale-[0.99] disabled:opacity-50"
              >
                <Play className="h-3.5 w-3.5" strokeWidth={1.75} />
                <span>{runningReconciler ? 'Running...' : 'Trigger Reconciler Run-Once'}</span>
              </button>
            </div>

            {reconcilerSummary && (
              <div className="grid grid-cols-3 gap-2 pt-1 font-mono text-xs tabular-nums sm:grid-cols-6">
                <div className="rounded-lg border border-slate-200 bg-white px-2.5 py-2">
                  <div className="text-[11px] text-slate-400">claimed</div>
                  <div className="font-semibold text-slate-900">{reconcilerSummary.claimed}</div>
                </div>
                <div className="rounded-lg border border-slate-200 bg-white px-2.5 py-2">
                  <div className="text-[11px] text-slate-400">success</div>
                  <div className="font-semibold text-[#059669]">
                    {reconcilerSummary.resolvedSuccess}
                  </div>
                </div>
                <div className="rounded-lg border border-slate-200 bg-white px-2.5 py-2">
                  <div className="text-[11px] text-slate-400">failed</div>
                  <div className="font-semibold text-[#DC2626]">
                    {reconcilerSummary.resolvedFailed}
                  </div>
                </div>
                <div className="rounded-lg border border-slate-200 bg-white px-2.5 py-2">
                  <div className="text-[11px] text-slate-400">resched</div>
                  <div className="font-semibold text-[#D97706]">
                    {reconcilerSummary.rescheduled}
                  </div>
                </div>
                <div className="rounded-lg border border-slate-200 bg-white px-2.5 py-2">
                  <div className="text-[11px] text-slate-400">manual</div>
                  <div className="font-semibold text-violet-700">
                    {reconcilerSummary.escalatedManualReview}
                  </div>
                </div>
                <div className="rounded-lg border border-slate-200 bg-white px-2.5 py-2">
                  <div className="text-[11px] text-slate-400">skipped</div>
                  <div className="font-semibold text-slate-500">
                    {reconcilerSummary.skippedConcurrent}
                  </div>
                </div>
              </div>
            )}
          </div>

          {/* Outbox Relay Once */}
          <div className="space-y-3 rounded-xl border border-slate-200 bg-slate-50/70 p-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <div className="text-sm font-semibold text-slate-900">Transactional Outbox Relay</div>
                <div className="text-xs text-slate-500">
                  Publishes queued transfer & audit events to Kafka
                </div>
              </div>
              <button
                type="button"
                disabled={runningOutbox}
                onClick={() => void handleRelayOutbox()}
                className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-4 text-xs font-medium text-slate-700 shadow-2xs transition-colors duration-150 hover:bg-slate-50 active:scale-[0.99] disabled:opacity-50"
              >
                <Send className="h-3.5 w-3.5 text-slate-500" strokeWidth={1.75} />
                <span>{runningOutbox ? 'Relaying...' : 'Relay Outbox Once'}</span>
              </button>
            </div>

            {outboxSummary && (
              <div className="grid grid-cols-3 gap-2 pt-1 font-mono text-xs tabular-nums">
                <div className="rounded-lg border border-slate-200 bg-white px-3 py-2">
                  <div className="text-[11px] text-slate-400">claimed</div>
                  <div className="font-semibold text-slate-900">{outboxSummary.claimed}</div>
                </div>
                <div className="rounded-lg border border-slate-200 bg-white px-3 py-2">
                  <div className="text-[11px] text-slate-400">sent</div>
                  <div className="font-semibold text-[#059669]">{outboxSummary.sent}</div>
                </div>
                <div className="rounded-lg border border-slate-200 bg-white px-3 py-2">
                  <div className="text-[11px] text-slate-400">failed</div>
                  <div
                    className={`font-semibold ${
                      outboxSummary.failed > 0 ? 'text-[#DC2626]' : 'text-slate-500'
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
        <div className="overflow-hidden rounded-xl border border-slate-200">
          <div className="flex items-center justify-between border-b border-slate-100 bg-slate-50/70 px-5 py-3">
            <div className="flex items-center gap-2">
              <span className="text-xs font-semibold text-slate-800">
                Manual Review Escalation Queue
              </span>
              <span className="rounded-full bg-white px-2 py-0.5 font-mono text-[11px] tabular-nums text-slate-500 ring-1 ring-slate-200">
                {manualItems.length} item(s)
              </span>
            </div>
            <button
              type="button"
              onClick={() => void loadManualReview()}
              disabled={loadingManual}
              className="inline-flex h-7 items-center gap-1.5 rounded-md border border-slate-200 bg-white px-2.5 text-xs font-medium text-slate-600 hover:bg-slate-50 hover:text-slate-900"
            >
              <RefreshCw
                className={`h-3 w-3 ${loadingManual ? 'animate-spin' : ''}`}
                strokeWidth={1.75}
              />
              <span>Refresh</span>
            </button>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-100 text-slate-500">
                  <th className="px-5 py-2.5 font-medium">Transfer</th>
                  <th className="px-4 py-2.5 font-medium">Route</th>
                  <th className="px-4 py-2.5 text-right font-medium">Amount</th>
                  <th className="px-4 py-2.5 text-right font-medium">Attempts</th>
                  <th className="px-4 py-2.5 font-medium">Updated</th>
                  <th className="px-5 py-2.5 font-medium">Operator Resolution</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {manualItems.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-6 py-8 text-center">
                      <div className="mx-auto flex max-w-xs flex-col items-center gap-1.5">
                        <div className="flex h-9 w-9 items-center justify-center rounded-full bg-[#ECFDF5] text-[#059669]">
                          <CheckCircle2 className="h-4 w-4" strokeWidth={1.75} />
                        </div>
                        <p className="text-sm font-medium text-slate-700">Queue is clear</p>
                        <p className="text-xs text-slate-500">
                          No transfers currently require manual operator intervention.
                        </p>
                      </div>
                    </td>
                  </tr>
                ) : (
                  manualItems.map((item) => (
                    <tr key={item.transferId} className="hover:bg-slate-50/70">
                      <td className="px-5 py-3">
                        <div className="flex items-center gap-2">
                          <StatusBadge status={item.status} />
                          <CopyableId value={item.transferId} label="transferId" />
                          <button
                            type="button"
                            onClick={() => onInspectXRay(item.transferId)}
                            className="inline-flex items-center gap-0.5 font-medium text-[#2563EB] hover:underline"
                          >
                            <span>X-Ray</span>
                            <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
                          </button>
                        </div>
                      </td>
                      <td className="px-4 py-3 font-mono text-slate-700">
                        {maskAccount(item.fromAccount)} → {maskAccount(item.toAccount)}
                      </td>
                      <td className="px-4 py-3 text-right font-mono font-semibold tabular-nums text-slate-900">
                        {formatVnd(item.amount)}
                      </td>
                      <td className="px-4 py-3 text-right font-mono tabular-nums text-slate-500">
                        {item.checkAttempts}
                      </td>
                      <td className="px-4 py-3 font-mono tabular-nums text-slate-500">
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
                            className="h-8 w-40 rounded-lg border border-slate-200 bg-white px-2.5 font-mono text-xs text-slate-800"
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
                            className="h-8 w-40 rounded-lg border border-slate-200 bg-white px-2.5 text-xs text-slate-800"
                          />
                          <button
                            type="button"
                            onClick={() => void handleResolveManual(item.transferId, 'SUCCESS')}
                            className="h-8 rounded-md border border-emerald-200 bg-[#ECFDF5] px-2.5 text-xs font-medium text-[#059669] hover:bg-emerald-100/80"
                          >
                            Resolve SUCCESS
                          </button>
                          <button
                            type="button"
                            onClick={() => void handleResolveManual(item.transferId, 'FAILED')}
                            className="h-8 rounded-md border border-red-200 bg-[#FEF2F2] px-2.5 text-xs font-medium text-[#DC2626] hover:bg-red-100/80"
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
