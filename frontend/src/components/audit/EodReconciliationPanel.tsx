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
    <section className="rounded-xl border border-slate-200 bg-white shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
            <Scale className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-semibold text-slate-900">End-of-Day Reconciliation (T+0)</h2>
              <span className="rounded-md bg-slate-100 px-2 py-0.5 font-mono text-[11px] text-slate-500">
                POST /api/v1/reconciliation/eod
              </span>
            </div>
            <p className="text-xs text-slate-500">
              Cross-checks daily Payment ledger records against Core ESB statements
            </p>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-2.5">
            <Calendar className="h-3.5 w-3.5 text-slate-400" strokeWidth={1.75} />
            <input
              type="date"
              aria-label="Reconciliation date"
              value={date}
              onChange={(e) => setDate(e.target.value)}
              className="bg-transparent font-mono text-xs tabular-nums text-slate-700 focus:outline-none"
            />
          </div>

          <select
            aria-label="Filter exception status"
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as ReconExceptionStatus | 'ALL')}
            className="h-9 rounded-lg border border-slate-200 bg-white px-2.5 text-xs font-medium text-slate-700"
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
            className="h-9 rounded-lg border border-slate-200 bg-white px-2.5 text-xs font-medium text-slate-700"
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
            className="h-9 w-28 rounded-lg border border-slate-200 bg-white px-2.5 font-mono text-xs text-slate-700"
          />

          <button
            type="button"
            onClick={() => void loadExceptions()}
            disabled={loading}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 text-slate-500 ${loading ? 'animate-spin' : ''}`}
              strokeWidth={1.75}
            />
            <span>Refresh</span>
          </button>

          <button
            type="button"
            onClick={() => void handleRunEod()}
            disabled={runningEod}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg bg-[#2563EB] px-4 text-xs font-medium text-white shadow-sm transition-colors duration-150 hover:bg-blue-700 active:scale-[0.99] disabled:opacity-50"
          >
            <Play className="h-3.5 w-3.5" strokeWidth={1.75} />
            <span>{runningEod ? 'Running EOD...' : 'Trigger EOD Reconciliation'}</span>
          </button>
        </div>
      </div>

      <div className="space-y-4 p-6">
        {problem && <ProblemBanner problem={problem} onDismiss={() => setProblem(null)} />}

        {/* Last EOD Run Summary Strip */}
        {summary && (
          <div className="grid grid-cols-2 gap-3 rounded-xl border border-slate-200 bg-slate-50/80 p-4 font-mono text-xs tabular-nums sm:grid-cols-6">
            <div>
              <div className="font-sans text-xs text-slate-500">Recon Date</div>
              <div className="mt-1 font-semibold text-slate-900">{summary.reconDate}</div>
            </div>
            <div>
              <div className="font-sans text-xs text-slate-500">Payment Checked</div>
              <div className="mt-1 font-semibold text-slate-900">
                {summary.paymentTransfersChecked}
              </div>
            </div>
            <div>
              <div className="font-sans text-xs text-slate-500">Core Checked</div>
              <div className="mt-1 font-semibold text-slate-900">{summary.coreEntriesChecked}</div>
            </div>
            <div>
              <div className="font-sans text-xs text-slate-500">Matched</div>
              <div className="mt-1 font-semibold text-[#059669]">{summary.matchedCount}</div>
            </div>
            <div>
              <div className="font-sans text-xs text-slate-500">Exceptions</div>
              <div
                className={`mt-1 font-semibold ${
                  summary.exceptionsDetected > 0 ? 'text-[#D97706]' : 'text-[#059669]'
                }`}
              >
                {summary.exceptionsDetected} ({summary.newExceptionsRecorded} new)
              </div>
            </div>
            <div className="text-right">
              <div className="font-sans text-xs text-slate-500">Executed At</div>
              <div className="mt-1 text-slate-500">{formatDateTime(summary.executedAt)}</div>
            </div>
          </div>
        )}

        {/* recon_exception Table */}
        <div className="overflow-hidden rounded-xl border border-slate-200">
          <div className="overflow-x-auto">
            <table className="w-full border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-100 bg-slate-50/70 text-slate-500">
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
              <tbody className="divide-y divide-slate-100">
                {exceptions.length === 0 ? (
                  <tr>
                    <td colSpan={8} className="px-6 py-10 text-center">
                      <div className="mx-auto flex max-w-xs flex-col items-center gap-2">
                        <div className="flex h-10 w-10 items-center justify-center rounded-full bg-[#ECFDF5] text-[#059669]">
                          <CheckCircle2 className="h-5 w-5" strokeWidth={1.75} />
                        </div>
                        <p className="text-sm font-medium text-slate-700">
                          No reconciliation exceptions
                        </p>
                        <p className="text-xs text-slate-500">
                          All payment records match Core ESB statements for the selected filters.
                        </p>
                      </div>
                    </td>
                  </tr>
                ) : (
                  exceptions.map((ex) => (
                    <tr
                      key={ex.id}
                      className="transition-colors duration-150 hover:bg-slate-50/80"
                    >
                      <td className="px-4 py-3">
                        <CopyableId value={ex.id} label="exceptionId" />
                      </td>
                      <td className="px-4 py-3 font-mono tabular-nums text-slate-600">
                        {ex.reconDate}
                      </td>
                      <td className="px-4 py-3">
                        <div className="inline-flex items-center gap-2">
                          <CopyableId value={ex.transferId} label="transferId" />
                          <button
                            type="button"
                            onClick={() => onInspectXRay(ex.transferId)}
                            className="inline-flex items-center gap-0.5 font-medium text-[#2563EB] hover:underline"
                          >
                            <span>X-Ray</span>
                            <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
                          </button>
                        </div>
                      </td>
                      <td className="px-4 py-3">
                        <StatusBadge status={ex.type} />
                      </td>
                      <td className="px-4 py-3 text-right font-mono font-medium tabular-nums text-slate-800">
                        {formatVnd(ex.ourAmount)}
                      </td>
                      <td className="px-4 py-3 text-right font-mono font-medium tabular-nums text-slate-800">
                        {formatVnd(ex.coreAmount)}
                      </td>
                      <td className="px-4 py-3">
                        <StatusBadge status={ex.status} />
                      </td>
                      <td className="px-4 py-3">
                        {ex.status === 'RESOLVED' ? (
                          <span className="text-slate-500">{ex.resolutionNote ?? 'Resolved'}</span>
                        ) : (
                          <div className="flex flex-wrap items-center gap-1.5">
                            <input
                              type="text"
                              placeholder="Resolution note"
                              value={noteMap[ex.id] ?? ''}
                              onChange={(e) =>
                                setNoteMap((m) => ({ ...m, [ex.id]: e.target.value }))
                              }
                              className="h-8 w-36 rounded-lg border border-slate-200 bg-white px-2.5 text-xs text-slate-800"
                            />
                            {ex.status === 'OPEN' && (
                              <button
                                type="button"
                                onClick={() => void handleTransition(ex.id, 'INVESTIGATING')}
                                className="h-8 rounded-md border border-amber-200 bg-[#FFFBEB] px-2.5 text-xs font-medium text-[#D97706] hover:bg-amber-100/80"
                              >
                                Investigate
                              </button>
                            )}
                            <button
                              type="button"
                              onClick={() => void handleTransition(ex.id, 'RESOLVED')}
                              className="h-8 rounded-md border border-emerald-200 bg-[#ECFDF5] px-2.5 text-xs font-medium text-[#059669] hover:bg-emerald-100/80"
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
