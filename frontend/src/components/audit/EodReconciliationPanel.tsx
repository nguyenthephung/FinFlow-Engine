import { ArrowRight, Calendar, CheckCircle2, Play, RefreshCw, Scale } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import {
  listReconExceptions,
  triggerEodReconciliation,
  updateReconException,
} from '../../lib/api/paymentApi';
import { formatDateTime, formatVnd, todayUtcIsoDate } from '../../lib/format';
import type {
  EodReconciliationSummary,
  ProblemDetail,
  ReconExceptionResponse,
  ReconExceptionStatus,
  ReconExceptionType,
} from '../../types/api';
import { CopyableId } from '../shared/CopyableId';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

interface EodReconciliationPanelProps {
  onInspectXRay: (transferId: string) => void;
}

const STATUS_OPTIONS: Array<ReconExceptionStatus | 'ALL'> = [
  'ALL',
  'OPEN',
  'INVESTIGATING',
  'RESOLVED',
];

const TYPE_OPTIONS: Array<ReconExceptionType | 'ALL'> = [
  'ALL',
  'MISSING_IN_CORE',
  'MISSING_IN_PAYMENT',
  'AMOUNT_MISMATCH',
  'STATUS_MISMATCH',
];

export function EodReconciliationPanel({ onInspectXRay }: EodReconciliationPanelProps) {
  const [date, setDate] = useState<string>(() => todayUtcIsoDate());
  const [statusFilter, setStatusFilter] = useState<ReconExceptionStatus | 'ALL'>('ALL');
  const [typeFilter, setTypeFilter] = useState<ReconExceptionType | 'ALL'>('ALL');
  const [operatorId, setOperatorId] = useState('ops-recon-01');

  const [summary, setSummary] = useState<EodReconciliationSummary | null>(null);
  const [exceptions, setExceptions] = useState<ReconExceptionResponse[]>([]);
  const [loading, setLoading] = useState(false);
  const [runningEod, setRunningEod] = useState(false);
  const [problem, setProblem] = useState<ProblemDetail | null>(null);
  const [noteMap, setNoteMap] = useState<Record<string, string>>({});

  const loadExceptions = useCallback(async () => {
    setLoading(true);
    const res = await listReconExceptions({
      date: date || undefined,
      status: statusFilter,
      type: typeFilter,
      page: 0,
      size: 30,
    });
    if (res.ok && res.data) {
      setExceptions(res.data.items);
      setProblem(null);
    } else {
      setProblem(res.problem);
    }
    setLoading(false);
  }, [date, statusFilter, typeFilter]);

  useEffect(() => {
    void loadExceptions();
  }, [loadExceptions]);

  const handleRunEod = async () => {
    setRunningEod(true);
    setProblem(null);
    const res = await triggerEodReconciliation(date || undefined, operatorId);
    if (res.ok && res.data) {
      setSummary(res.data);
      await loadExceptions();
    } else {
      setProblem(res.problem);
    }
    setRunningEod(false);
  };

  const handleTransition = async (id: string, nextStatus: ReconExceptionStatus) => {
    setProblem(null);
    const note =
      noteMap[id]?.trim() ||
      (nextStatus === 'INVESTIGATING'
        ? 'Assigned to ops investigation'
        : 'Reconciled and verified against core ledger');
    const res = await updateReconException(id, operatorId, {
      status: nextStatus,
      resolutionNote: note,
    });
    if (res.ok) {
      await loadExceptions();
    } else {
      setProblem(res.problem);
    }
  };

  return (
    <section className="rounded-xl border border-zinc-800/90 bg-[#111115]">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-zinc-800/80 px-4 py-3.5 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-zinc-300">
            <Scale className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-sm font-semibold text-zinc-100">End-of-Day Reconciliation (T+0)</h2>
              <span className="rounded border border-zinc-800 bg-zinc-900 px-2 py-0.5 font-mono text-[11px] text-zinc-400">
                POST /api/v1/reconciliation/eod
              </span>
            </div>
            <p className="text-xs text-zinc-400">
              Cross-checks daily Payment ledger records against Core ESB statements
            </p>
          </div>
        </div>

        <div className="flex w-full flex-wrap items-center gap-2 sm:w-auto">
          <div className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5">
            <Calendar className="h-3.5 w-3.5 shrink-0 text-zinc-400" strokeWidth={1.75} />
            <input
              type="date"
              aria-label="Reconciliation date"
              value={date}
              onChange={(e) => setDate(e.target.value)}
              className="bg-transparent font-mono text-xs tabular-nums text-zinc-200 focus:outline-none"
            />
          </div>

          <select
            aria-label="Filter exception status"
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as ReconExceptionStatus | 'ALL')}
            className="h-9 flex-1 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 text-xs font-medium text-zinc-200 sm:flex-none"
          >
            {STATUS_OPTIONS.map((s) => (
              <option key={s} value={s}>
                {s}
              </option>
            ))}
          </select>

          <select
            aria-label="Filter exception type"
            value={typeFilter}
            onChange={(e) => setTypeFilter(e.target.value as ReconExceptionType | 'ALL')}
            className="h-9 flex-1 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 text-xs font-medium text-zinc-200 sm:flex-none"
          >
            {TYPE_OPTIONS.map((t) => (
              <option key={t} value={t}>
                {t}
              </option>
            ))}
          </select>

          <input
            type="text"
            aria-label="Reconciliation operator ID"
            value={operatorId}
            onChange={(e) => setOperatorId(e.target.value)}
            className="h-9 w-28 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 font-mono text-xs text-zinc-200"
          />

          <button
            type="button"
            onClick={() => void loadExceptions()}
            disabled={loading}
            className="inline-flex h-9 items-center justify-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-900 px-3 text-xs font-medium text-zinc-200 hover:border-zinc-700"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 text-zinc-400 ${loading ? 'animate-spin' : ''}`}
              strokeWidth={1.75}
            />
            <span>Refresh</span>
          </button>

          <button
            type="button"
            onClick={() => void handleRunEod()}
            disabled={runningEod}
            className="inline-flex h-9 w-full items-center justify-center gap-1.5 rounded-lg bg-emerald-500 px-4 text-xs font-semibold text-zinc-950 transition-colors duration-150 hover:bg-emerald-400 active:scale-[0.99] disabled:opacity-50 sm:w-auto"
          >
            <Play className="h-3.5 w-3.5" strokeWidth={2} />
            <span>{runningEod ? 'Running EOD...' : 'Run EOD Reconciliation'}</span>
          </button>
        </div>
      </div>

      <div className="space-y-4 p-4 sm:p-5">
        {problem && <ProblemBanner problem={problem} onDismiss={() => setProblem(null)} />}

        {/* Last EOD Run Summary Strip */}
        {summary && (
          <div className="grid grid-cols-2 gap-3 rounded-xl border border-zinc-800 bg-zinc-950/70 p-4 font-mono text-xs tabular-nums sm:grid-cols-3 lg:grid-cols-6">
            <div>
              <div className="font-sans text-xs text-zinc-500">Recon Date</div>
              <div className="mt-1 font-semibold text-zinc-100">{summary.reconDate}</div>
            </div>
            <div>
              <div className="font-sans text-xs text-zinc-500">Payment Checked</div>
              <div className="mt-1 font-semibold text-zinc-100">
                {summary.paymentTransfersChecked}
              </div>
            </div>
            <div>
              <div className="font-sans text-xs text-zinc-500">Core Checked</div>
              <div className="mt-1 font-semibold text-zinc-100">{summary.coreEntriesChecked}</div>
            </div>
            <div>
              <div className="font-sans text-xs text-zinc-500">Matched</div>
              <div className="mt-1 font-semibold text-emerald-400">{summary.matchedCount}</div>
            </div>
            <div>
              <div className="font-sans text-xs text-zinc-500">Exceptions</div>
              <div
                className={`mt-1 font-semibold ${
                  summary.exceptionsDetected > 0 ? 'text-amber-400' : 'text-emerald-400'
                }`}
              >
                {summary.exceptionsDetected} ({summary.newExceptionsRecorded} new)
              </div>
            </div>
            <div className="text-left lg:text-right">
              <div className="font-sans text-xs text-zinc-500">Executed At</div>
              <div className="mt-1 text-zinc-400">{formatDateTime(summary.executedAt)}</div>
            </div>
          </div>
        )}

        {/* recon_exception Table */}
        <div className="overflow-hidden rounded-xl border border-zinc-800">
          <div className="overflow-x-auto">
            <table className="w-full border-collapse text-left text-xs whitespace-nowrap">
              <thead>
                <tr className="border-b border-zinc-800/80 bg-zinc-950/60 text-zinc-400">
                  <th className="px-4 py-3 font-medium">Exception ID</th>
                  <th className="px-4 py-3 font-medium">Date</th>
                  <th className="px-4 py-3 font-medium">Transfer ID</th>
                  <th className="px-4 py-3 font-medium">Discrepancy Type</th>
                  <th className="px-4 py-3 text-right font-medium">Payment Amt</th>
                  <th className="px-4 py-3 text-right font-medium">Core Amt</th>
                  <th className="px-4 py-3 font-medium">Status</th>
                  <th className="px-4 py-3 font-medium">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-zinc-800/70">
                {exceptions.length === 0 ? (
                  <tr>
                    <td colSpan={8} className="px-6 py-10 text-center">
                      <div className="mx-auto flex max-w-xs flex-col items-center gap-2">
                        <div className="flex h-10 w-10 items-center justify-center rounded-full border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
                          <CheckCircle2 className="h-5 w-5" strokeWidth={1.75} />
                        </div>
                        <p className="text-sm font-medium text-zinc-200">
                          No reconciliation exceptions
                        </p>
                        <p className="text-xs text-zinc-500">
                          All payment records match Core ESB statements for the selected filters.
                        </p>
                      </div>
                    </td>
                  </tr>
                ) : (
                  exceptions.map((ex) => (
                    <tr
                      key={ex.id}
                      className="transition-colors duration-150 hover:bg-zinc-900/60"
                    >
                      <td className="px-4 py-3">
                        <CopyableId value={ex.id} label="exceptionId" />
                      </td>
                      <td className="px-4 py-3 font-mono tabular-nums text-zinc-400">
                        {ex.reconDate}
                      </td>
                      <td className="px-4 py-3">
                        <div className="inline-flex items-center gap-2">
                          <CopyableId value={ex.transferId} label="transferId" />
                          <button
                            type="button"
                            onClick={() => onInspectXRay(ex.transferId)}
                            className="inline-flex items-center gap-0.5 font-medium text-emerald-400 hover:underline"
                          >
                            <span>X-Ray</span>
                            <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
                          </button>
                        </div>
                      </td>
                      <td className="px-4 py-3">
                        <StatusBadge status={ex.type} />
                      </td>
                      <td className="px-4 py-3 text-right font-mono font-medium tabular-nums text-zinc-200">
                        {formatVnd(ex.ourAmount)}
                      </td>
                      <td className="px-4 py-3 text-right font-mono font-medium tabular-nums text-zinc-200">
                        {formatVnd(ex.coreAmount)}
                      </td>
                      <td className="px-4 py-3">
                        <StatusBadge status={ex.status} />
                      </td>
                      <td className="px-4 py-3">
                        {ex.status === 'RESOLVED' ? (
                          <span className="text-zinc-500">{ex.resolutionNote ?? 'Resolved'}</span>
                        ) : (
                          <div className="flex flex-wrap items-center gap-1.5">
                            <input
                              type="text"
                              placeholder="Resolution note"
                              value={noteMap[ex.id] ?? ''}
                              onChange={(e) =>
                                setNoteMap((m) => ({ ...m, [ex.id]: e.target.value }))
                              }
                              className="h-8 w-36 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 text-xs text-zinc-100"
                            />
                            {ex.status === 'OPEN' && (
                              <button
                                type="button"
                                onClick={() => void handleTransition(ex.id, 'INVESTIGATING')}
                                className="h-8 rounded border border-amber-500/35 bg-amber-500/12 px-2.5 text-xs font-medium text-amber-300 hover:bg-amber-500/20"
                              >
                                Investigate
                              </button>
                            )}
                            <button
                              type="button"
                              onClick={() => void handleTransition(ex.id, 'RESOLVED')}
                              className="h-8 rounded border border-emerald-500/35 bg-emerald-500/12 px-2.5 text-xs font-medium text-emerald-300 hover:bg-emerald-500/20"
                            >
                              Resolve
                            </button>
                          </div>
                        )}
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
