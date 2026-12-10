import { ArrowRight, ClipboardCheck, Plus, RefreshCw, ShieldCheck } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import {
  approveApproval,
  createApproval,
  listApprovals,
  rejectApproval,
  returnApproval,
  submitApproval,
  updateApproval,
} from '../../lib/api/paymentApi';
import type { ApprovalFormPreset } from '../../lib/demoScenarios';
import { formatVnd, maskAccount } from '../../lib/format';
import type {
  ApprovalResponse,
  ApprovalStatus,
  CoreAccountResponse,
  ProblemDetail,
} from '../../types/api';
import { CopyableId } from '../shared/CopyableId';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

interface MakerCheckerPanelProps {
  actorId: string;
  accounts: CoreAccountResponse[];
  scenarioPreset?: ApprovalFormPreset | null;
  onApprovalSettled: (transferId?: string) => void;
  onInspectXRay: (transferId: string) => void;
  onPendingCountChange?: (count: number) => void;
}

const STATUS_FILTERS: Array<ApprovalStatus | 'ALL'> = [
  'ALL',
  'DRAFT',
  'PENDING_APPROVAL',
  'RETURNED',
  'APPROVED',
  'REJECTED',
];

export function MakerCheckerPanel({
  actorId,
  accounts,
  scenarioPreset,
  onApprovalSettled,
  onInspectXRay,
  onPendingCountChange,
}: MakerCheckerPanelProps) {
  const [statusFilter, setStatusFilter] = useState<ApprovalStatus | 'ALL'>('ALL');
  const [items, setItems] = useState<ApprovalResponse[]>([]);
  const [loading, setLoading] = useState(false);
  const [problem, setProblem] = useState<ProblemDetail | null>(null);
  const [problemStatus, setProblemStatus] = useState<number | undefined>(undefined);

  const [showCreate, setShowCreate] = useState(false);
  const [draftFrom, setDraftFrom] = useState('1000000001');
  const [draftTo, setDraftTo] = useState('1000000002');
  const [draftAmount, setDraftAmount] = useState('75000000.00');
  const [draftDesc, setDraftDesc] = useState('High-value treasury settlement');
  const [submitImmediately, setSubmitImmediately] = useState(true);

  const [decisionReason, setDecisionReason] = useState('Verified supporting invoice');
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editAmount, setEditAmount] = useState('');
  const [editDesc, setEditDesc] = useState('');

  const loadApprovals = useCallback(async () => {
    setLoading(true);
    const [filteredRes, pendingRes] = await Promise.all([
      listApprovals({ status: statusFilter, page: 0, size: 30 }),
      listApprovals({ status: 'PENDING_APPROVAL', page: 0, size: 1 }),
    ]);

    if (filteredRes.ok && filteredRes.data) {
      setItems(filteredRes.data.items);
    } else if (filteredRes.problem) {
      setProblem(filteredRes.problem);
      setProblemStatus(filteredRes.status);
    }

    if (pendingRes.ok && pendingRes.data) {
      onPendingCountChange?.(pendingRes.data.totalElements);
    }

    setLoading(false);
  }, [statusFilter, onPendingCountChange]);

  useEffect(() => {
    void loadApprovals();
  }, [loadApprovals]);

  useEffect(() => {
    if (!scenarioPreset) return;
    setDraftFrom(scenarioPreset.fromAccount);
    setDraftTo(scenarioPreset.toAccount);
    setDraftAmount(scenarioPreset.amount);
    setDraftDesc(scenarioPreset.description);
    setSubmitImmediately(true);
    setShowCreate(scenarioPreset.openCreateForm);
    setProblem(null);
  }, [scenarioPreset]);

  const handleCreateDraft = async (e: React.FormEvent) => {
    e.preventDefault();
    setProblem(null);
    const res = await createApproval(actorId, {
      fromAccount: draftFrom,
      toAccount: draftTo,
      amount: draftAmount.trim(),
      currency: 'VND',
      description: draftDesc.trim() || undefined,
      submitImmediately,
    });
    if (res.ok) {
      setShowCreate(false);
      await loadApprovals();
    } else {
      setProblem(res.problem);
      setProblemStatus(res.status);
    }
  };

  const handleSubmitDraft = async (id: string) => {
    setProblem(null);
    const res = await submitApproval(id, actorId);
    if (res.ok) {
      await loadApprovals();
    } else {
      setProblem(res.problem);
      setProblemStatus(res.status);
    }
  };

  const handleSaveEdit = async (item: ApprovalResponse) => {
    setProblem(null);
    const res = await updateApproval(item.approvalId, actorId, {
      fromAccount: item.fromAccount,
      toAccount: item.toAccount,
      amount: editAmount.trim() || String(item.amount),
      currency: item.currency,
      description: editDesc.trim() || undefined,
    });
    if (res.ok) {
      setEditingId(null);
      await loadApprovals();
    } else {
      setProblem(res.problem);
      setProblemStatus(res.status);
    }
  };

  const handleApprove = async (id: string) => {
    setProblem(null);
    const res = await approveApproval(id, actorId, decisionReason.trim() || undefined);
    if (res.ok) {
      await loadApprovals();
      onApprovalSettled(res.data?.transferId ?? undefined);
    } else {
      setProblem(res.problem);
      setProblemStatus(res.status);
    }
  };

  const handleReturn = async (id: string) => {
    setProblem(null);
    const res = await returnApproval(id, actorId, decisionReason.trim() || 'Returned for correction');
    if (res.ok) {
      await loadApprovals();
    } else {
      setProblem(res.problem);
      setProblemStatus(res.status);
    }
  };

  const handleReject = async (id: string) => {
    setProblem(null);
    const res = await rejectApproval(id, actorId, decisionReason.trim() || 'Rejected by checker');
    if (res.ok) {
      await loadApprovals();
    } else {
      setProblem(res.problem);
      setProblemStatus(res.status);
    }
  };

  const accountOptions =
    accounts.length > 0
      ? accounts
      : [
          {
            accountNo: '1000000001',
            ownerName: 'Account 0001',
            balance: '0',
            currency: 'VND',
            status: 'ACTIVE' as const,
            updatedAt: '',
          },
          {
            accountNo: '1000000002',
            ownerName: 'Account 0002',
            balance: '0',
            currency: 'VND',
            status: 'ACTIVE' as const,
            updatedAt: '',
          },
        ];

  return (
    <section className="rounded-xl border border-zinc-800/90 bg-[#111115]">
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800/80 px-4 py-3.5 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-amber-500/25 bg-amber-500/10 text-amber-400">
            <ShieldCheck className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <h2 className="text-sm font-semibold text-zinc-100">Approval Queue (&gt; 50M VND)</h2>
            <p className="text-xs text-zinc-400">
              Dual-control Maker-Checker · Acting as{' '}
              <span className="font-mono font-medium text-zinc-200">{actorId}</span>
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => setShowCreate((v) => !v)}
            className="inline-flex h-8 items-center gap-1 rounded-lg bg-emerald-500 px-3 text-xs font-semibold text-zinc-950 transition-colors duration-150 hover:bg-emerald-400"
          >
            <Plus className="h-3.5 w-3.5" strokeWidth={2} />
            <span>New Request</span>
          </button>
          <button
            type="button"
            onClick={() => void loadApprovals()}
            disabled={loading}
            aria-label="Refresh approval queue"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-zinc-400 transition-colors duration-150 hover:border-zinc-700 hover:text-zinc-100"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} strokeWidth={1.75} />
          </button>
        </div>
      </div>

      {/* Filter & Decision Reason Bar */}
      <div className="flex flex-col gap-2.5 border-b border-zinc-800/80 bg-zinc-950/50 px-4 py-2.5 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between sm:gap-3 sm:px-5">
        <div className="flex items-center gap-2">
          <span className="text-xs font-medium text-zinc-400">Filter</span>
          <select
            aria-label="Filter approvals by status"
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as ApprovalStatus | 'ALL')}
            className="h-8 flex-1 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 text-xs font-medium text-zinc-200 sm:flex-none"
          >
            {STATUS_FILTERS.map((st) => (
              <option key={st} value={st}>
                {st}
              </option>
            ))}
          </select>
        </div>

        <div className="flex min-w-0 flex-1 items-center gap-2 sm:min-w-[180px]">
          <span className="shrink-0 text-xs text-zinc-400">Note</span>
          <input
            type="text"
            value={decisionReason}
            onChange={(e) => setDecisionReason(e.target.value)}
            placeholder="Approval or rejection reason"
            className="h-8 min-w-0 flex-1 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 text-xs text-zinc-100"
          />
        </div>
      </div>

      {problem && (
        <div className="px-5 pt-4">
          <ProblemBanner
            problem={problem}
            status={problemStatus}
            onDismiss={() => setProblem(null)}
          />
        </div>
      )}

      {/* Create >50M Draft Form */}
      {showCreate && (
        <form
          onSubmit={(e) => void handleCreateDraft(e)}
          className="space-y-3 border-b border-zinc-800 bg-zinc-950/70 px-4 py-4 text-xs sm:px-5"
        >
          <div className="text-xs font-semibold text-zinc-200">
            Create High-Value Transfer Request (&gt; 50,000,000 VND)
          </div>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <select
              value={draftFrom}
              onChange={(e) => setDraftFrom(e.target.value)}
              className="h-9 w-full rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 font-mono text-xs text-zinc-200"
            >
              {accountOptions.map((a) => (
                <option key={a.accountNo} value={a.accountNo}>
                  From {maskAccount(a.accountNo)}
                </option>
              ))}
            </select>
            <select
              value={draftTo}
              onChange={(e) => setDraftTo(e.target.value)}
              className="h-9 w-full rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 font-mono text-xs text-zinc-200"
            >
              {accountOptions.map((a) => (
                <option key={a.accountNo} value={a.accountNo}>
                  To {maskAccount(a.accountNo)}
                </option>
              ))}
            </select>
          </div>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <input
              type="text"
              value={draftAmount}
              onChange={(e) => setDraftAmount(e.target.value)}
              placeholder="75000000.00"
              className="h-9 w-full rounded-lg border border-zinc-800 bg-zinc-900 px-3 text-right font-mono text-xs font-medium tabular-nums text-zinc-100"
            />
            <input
              type="text"
              value={draftDesc}
              onChange={(e) => setDraftDesc(e.target.value)}
              placeholder="Description"
              className="h-9 w-full rounded-lg border border-zinc-800 bg-zinc-900 px-3 text-xs text-zinc-100"
            />
          </div>
          <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
            <label className="inline-flex items-center gap-2 text-xs text-zinc-400">
              <input
                type="checkbox"
                checked={submitImmediately}
                onChange={(e) => setSubmitImmediately(e.target.checked)}
                className="rounded border-zinc-700 bg-zinc-900 accent-emerald-500"
              />
              <span>Submit immediately for Checker review</span>
            </label>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => setShowCreate(false)}
                className="h-8 rounded-lg border border-zinc-800 bg-zinc-900 px-3 text-xs font-medium text-zinc-300 hover:bg-zinc-800"
              >
                Cancel
              </button>
              <button
                type="submit"
                className="h-8 rounded-lg bg-emerald-500 px-3.5 text-xs font-semibold text-zinc-950 hover:bg-emerald-400"
              >
                Create Request
              </button>
            </div>
          </div>
        </form>
      )}

      {/* Approvals list */}
      <div className="max-h-96 divide-y divide-zinc-800/70 overflow-y-auto">
        {items.length === 0 ? (
          <div className="px-6 py-10 text-center">
            <div className="mx-auto flex max-w-xs flex-col items-center gap-2">
              <div className="flex h-10 w-10 items-center justify-center rounded-full border border-zinc-800 bg-zinc-900 text-zinc-500">
                <ClipboardCheck className="h-5 w-5" strokeWidth={1.5} />
              </div>
              <p className="text-sm font-medium text-zinc-300">No approval requests</p>
              <p className="text-xs text-zinc-500">
                Click <span className="font-medium text-zinc-300">New Request</span> to create a transfer exceeding 50,000,000 VND.
              </p>
            </div>
          </div>
        ) : (
          items.map((item) => {
            const isEditable = item.status === 'DRAFT' || item.status === 'RETURNED';
            const isPending = item.status === 'PENDING_APPROVAL';
            const isEditing = editingId === item.approvalId;

            return (
              <div
                key={item.approvalId}
                className="space-y-2 px-4 py-3.5 text-sm transition-colors duration-150 hover:bg-zinc-900/60 sm:px-5"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <StatusBadge status={item.status} />
                    <CopyableId value={item.approvalId} label="approvalId" />
                  </div>
                  <span className="font-mono text-sm font-semibold tabular-nums text-zinc-100">
                    {formatVnd(item.amount)}
                  </span>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-zinc-500">
                  <span className="font-mono text-zinc-300">
                    {maskAccount(item.fromAccount)} → {maskAccount(item.toAccount)}
                  </span>
                  <span>
                    Maker <span className="font-mono text-zinc-300">{item.makerId}</span>
                    {item.checkerId ? (
                      <>
                        {' '}
                        · Checker <span className="font-mono text-zinc-300">{item.checkerId}</span>
                      </>
                    ) : null}
                  </span>
                </div>

                {item.decisionReason && (
                  <p className="text-xs text-zinc-400">Note: {item.decisionReason}</p>
                )}

                {isEditing ? (
                  <div className="flex flex-wrap items-center gap-2 pt-1">
                    <input
                      type="text"
                      value={editAmount}
                      onChange={(e) => setEditAmount(e.target.value)}
                      className="h-8 w-full rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 text-right font-mono text-xs tabular-nums text-zinc-100 sm:w-32"
                    />
                    <input
                      type="text"
                      value={editDesc}
                      onChange={(e) => setEditDesc(e.target.value)}
                      className="h-8 min-w-[140px] flex-1 rounded-lg border border-zinc-800 bg-zinc-950 px-2.5 text-xs text-zinc-100"
                    />
                    <button
                      type="button"
                      onClick={() => void handleSaveEdit(item)}
                      className="h-8 rounded-lg bg-emerald-500 px-3 text-xs font-semibold text-zinc-950"
                    >
                      Save
                    </button>
                    <button
                      type="button"
                      onClick={() => setEditingId(null)}
                      className="h-8 rounded-lg border border-zinc-800 bg-zinc-900 px-3 text-xs text-zinc-300"
                    >
                      Cancel
                    </button>
                  </div>
                ) : (
                  <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                    <div className="flex flex-wrap items-center gap-2">
                      {isEditable && (
                        <>
                          <button
                            type="button"
                            onClick={() => void handleSubmitDraft(item.approvalId)}
                            className="h-7 rounded bg-emerald-500 px-2.5 text-xs font-semibold text-zinc-950 hover:bg-emerald-400"
                          >
                            Submit
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setEditingId(item.approvalId);
                              setEditAmount(String(item.amount));
                              setEditDesc(item.description ?? '');
                            }}
                            className="h-7 rounded border border-zinc-800 bg-zinc-900 px-2.5 text-xs font-medium text-zinc-200 hover:bg-zinc-800"
                          >
                            Edit
                          </button>
                        </>
                      )}

                      {isPending && (
                        <>
                          <button
                            type="button"
                            onClick={() => void handleApprove(item.approvalId)}
                            className="h-7 rounded border border-emerald-500/35 bg-emerald-500/12 px-2.5 text-xs font-medium text-emerald-300 hover:bg-emerald-500/20"
                          >
                            Approve
                          </button>
                          <button
                            type="button"
                            onClick={() => void handleReturn(item.approvalId)}
                            className="h-7 rounded border border-amber-500/35 bg-amber-500/12 px-2.5 text-xs font-medium text-amber-300 hover:bg-amber-500/20"
                          >
                            Return
                          </button>
                          <button
                            type="button"
                            onClick={() => void handleReject(item.approvalId)}
                            className="h-7 rounded border border-red-500/35 bg-red-500/12 px-2.5 text-xs font-medium text-red-300 hover:bg-red-500/20"
                          >
                            Reject
                          </button>
                        </>
                      )}
                    </div>

                    {item.transferId && (
                      <div className="flex items-center gap-2">
                        <CopyableId value={item.transferId} label="transferId" />
                        <button
                          type="button"
                          onClick={() => onInspectXRay(item.transferId!)}
                          className="inline-flex items-center gap-0.5 text-xs font-medium text-emerald-400 hover:underline"
                        >
                          <span>X-Ray</span>
                          <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
                        </button>
                      </div>
                    )}
                  </div>
                )}
              </div>
            );
          })
        )}
      </div>
    </section>
  );
}
