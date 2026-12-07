import { ArrowRight, ArrowRightLeft, CheckCircle2, Info, RefreshCw, Send, Zap } from 'lucide-react';
import { useEffect, useState } from 'react';
import { listCoreAccounts } from '../../lib/api/coreApi';
import { createTransfer } from '../../lib/api/paymentApi';
import {
  exceedsMakerCheckerThreshold,
  formatMinorUnitsVnd,
  formatMs,
  formatVnd,
  maskAccount,
  parseAmountMinorUnits,
} from '../../lib/format';
import { generateUuidV4 } from '../../lib/trace';
import type {
  ApiResult,
  CoreAccountResponse,
  TransferResponse,
} from '../../types/api';
import { CopyableId } from '../shared/CopyableId';
import type { TransferFormPreset } from '../../lib/demoScenarios';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

interface StormRow {
  reqIndex: number;
  httpStatus: number;
  replayed: boolean;
  transferStatus: string;
  transferId: string | null;
  errorCode: string | null;
  durationMs: number;
}

interface StormBalanceDelta {
  accountNo: string;
  beforeMinor: bigint;
  afterMinor: bigint;
  debitedMinor: bigint;
  expectedSingleMinor: bigint | null;
}

interface TransferFormPanelProps {
  userId: string;
  accounts: CoreAccountResponse[];
  scenarioPreset?: TransferFormPreset | null;
  onTransferComplete: (transferId?: string) => void;
  onInspectXRay: (transferId: string) => void;
}

export function TransferFormPanel({
  userId,
  accounts,
  scenarioPreset,
  onTransferComplete,
  onInspectXRay,
}: TransferFormPanelProps) {
  const [fromAccount, setFromAccount] = useState('1000000001');
  const [toAccount, setToAccount] = useState('1000000002');
  const [amount, setAmount] = useState('100000.00');
  const [description, setDescription] = useState('Internal treasury settlement');
  const [idempotencyKey, setIdempotencyKey] = useState<string>(() => generateUuidV4());

  const [submitting, setSubmitting] = useState(false);
  const [storming, setStorming] = useState(false);
  const [lastResult, setLastResult] = useState<ApiResult<TransferResponse> | null>(null);
  const [stormRows, setStormRows] = useState<StormRow[]>([]);
  const [stormBalanceDelta, setStormBalanceDelta] = useState<StormBalanceDelta | null>(null);

  useEffect(() => {
    if (!scenarioPreset) return;
    setFromAccount(scenarioPreset.fromAccount);
    setToAccount(scenarioPreset.toAccount);
    setAmount(scenarioPreset.amount);
    setDescription(scenarioPreset.description);
    if (scenarioPreset.regenerateKey !== false) {
      setIdempotencyKey(generateUuidV4());
    }
    setLastResult(null);
    setStormRows([]);
    setStormBalanceDelta(null);
  }, [scenarioPreset]);

  const aboveMakerThreshold = exceedsMakerCheckerThreshold(amount);

  const handleRegenerateKey = () => {
    setIdempotencyKey(generateUuidV4());
    setLastResult(null);
  };

  const handleSubmitTransfer = async (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setStormRows([]);
    setStormBalanceDelta(null);

    const res = await createTransfer(userId, idempotencyKey, {
      fromAccount,
      toAccount,
      amount: amount.trim(),
      currency: 'VND',
      description: description.trim() || undefined,
    });

    setLastResult(res);
    setSubmitting(false);
    onTransferComplete(res.data?.transferId);
  };

  const handleFire5xDuplicate = async () => {
    setStorming(true);
    setLastResult(null);
    setStormBalanceDelta(null);

    const trimmedAmount = amount.trim();
    const expectedSingleMinor = parseAmountMinorUnits(trimmedAmount);

    // Snapshot source account balance before firing the 5x parallel storm
    let beforeMinor: bigint | null = null;
    const preSnap = await listCoreAccounts();
    const preList = preSnap.ok && preSnap.data ? preSnap.data : accounts;
    const preAcc = preList.find((a) => a.accountNo === fromAccount);
    if (preAcc) {
      beforeMinor = parseAmountMinorUnits(String(preAcc.balance));
    }

    const payload = {
      fromAccount,
      toAccount,
      amount: trimmedAmount,
      currency: 'VND',
      description: description.trim() || '5x duplicate idempotency verification',
    };

    const requests = Array.from({ length: 5 }, (_, idx) =>
      createTransfer(userId, idempotencyKey, payload).then((res): StormRow => ({
        reqIndex: idx + 1,
        httpStatus: res.status,
        replayed: res.idempotentReplayed,
        transferStatus: res.data?.status ?? (res.problem?.code ?? `HTTP_${res.status}`),
        transferId: res.data?.transferId ?? null,
        errorCode: res.problem?.code ?? null,
        durationMs: res.durationMs,
      })),
    );

    const rows = await Promise.all(requests);

    // Re-query Core Banking balance after storm to prove exact single debit
    const postSnap = await listCoreAccounts();
    const postAcc =
      postSnap.ok && postSnap.data
        ? postSnap.data.find((a) => a.accountNo === fromAccount)
        : undefined;
    const afterMinor = postAcc ? parseAmountMinorUnits(String(postAcc.balance)) : null;

    if (beforeMinor !== null && afterMinor !== null) {
      setStormBalanceDelta({
        accountNo: fromAccount,
        beforeMinor,
        afterMinor,
        debitedMinor: beforeMinor - afterMinor,
        expectedSingleMinor,
      });
    }

    setStormRows(rows);
    setStorming(false);

    const firstTransferId = rows.find((r) => r.transferId)?.transferId ?? undefined;
    onTransferComplete(firstTransferId);
  };

  const primaryCount = stormRows.filter(
    (r) => (r.httpStatus === 200 || r.httpStatus === 202) && !r.replayed,
  ).length;
  const replayCount = stormRows.filter((r) => r.replayed).length;
  const conflictCount = stormRows.filter((r) => r.httpStatus === 409).length;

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
    <section className="rounded-xl border border-slate-200 bg-white shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-blue-50 text-[#2563EB]">
            <ArrowRightLeft className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-semibold text-slate-900">Internal Transfer</h2>
              <span className="rounded-md bg-slate-100 px-2 py-0.5 font-mono text-[11px] text-slate-500">
                POST /api/v1/transfers
              </span>
            </div>
            <p className="text-xs text-slate-500">
              Instant synchronous settlement protected by idempotency keys
            </p>
          </div>
        </div>
        <span className="rounded-full border border-slate-200 bg-slate-50 px-2.5 py-1 text-xs text-slate-600">
          Initiator: <span className="font-mono font-medium text-slate-800">{userId}</span>
        </span>
      </div>

      <form onSubmit={(e) => void handleSubmitTransfer(e)} className="space-y-5 p-6">
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <label htmlFor="from-account" className="block text-xs font-medium text-slate-700">
              Source Account
            </label>
            <select
              id="from-account"
              value={fromAccount}
              onChange={(e) => setFromAccount(e.target.value)}
              className="h-10 w-full rounded-lg border border-slate-200 bg-white px-3 font-mono text-xs text-slate-900 shadow-2xs transition-colors duration-150 hover:border-slate-300"
            >
              {accountOptions.map((acc) => (
                <option key={acc.accountNo} value={acc.accountNo}>
                  {maskAccount(acc.accountNo)} — {acc.ownerName} ({acc.status})
                </option>
              ))}
            </select>
          </div>

          <div className="space-y-1.5">
            <label htmlFor="to-account" className="block text-xs font-medium text-slate-700">
              Destination Account
            </label>
            <select
              id="to-account"
              value={toAccount}
              onChange={(e) => setToAccount(e.target.value)}
              className="h-10 w-full rounded-lg border border-slate-200 bg-white px-3 font-mono text-xs text-slate-900 shadow-2xs transition-colors duration-150 hover:border-slate-300"
            >
              {accountOptions.map((acc) => (
                <option key={acc.accountNo} value={acc.accountNo}>
                  {maskAccount(acc.accountNo)} — {acc.ownerName} ({acc.status})
                </option>
              ))}
            </select>
          </div>
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <div className="flex items-center justify-between">
              <label htmlFor="transfer-amount" className="text-xs font-medium text-slate-700">
                Transfer Amount (VND)
              </label>
              <span className="font-mono text-xs font-medium tabular-nums text-slate-500">
                {formatVnd(amount)}
              </span>
            </div>
            <input
              id="transfer-amount"
              type="text"
              inputMode="decimal"
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              placeholder="100000.00"
              className="h-10 w-full rounded-lg border border-slate-200 bg-white px-3.5 text-right font-mono text-sm font-medium tabular-nums text-slate-900 shadow-2xs transition-colors duration-150 hover:border-slate-300"
            />
            {aboveMakerThreshold && (
              <p className="text-xs text-[#D97706]">
                Exceeds 50,000,000 VND — direct transfer requires dual approval via the Approval Queue.
              </p>
            )}
          </div>

          <div className="space-y-1.5">
            <label htmlFor="transfer-desc" className="block text-xs font-medium text-slate-700">
              Payment Memo
            </label>
            <input
              id="transfer-desc"
              type="text"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              maxLength={255}
              placeholder="Optional reference note"
              className="h-10 w-full rounded-lg border border-slate-200 bg-white px-3.5 text-sm text-slate-900 shadow-2xs transition-colors duration-150 hover:border-slate-300"
            />
          </div>
        </div>

        {/* Idempotency-Key control bar */}
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-slate-200 bg-slate-50/80 px-4 py-3">
          <div className="flex flex-wrap items-center gap-2.5">
            <span className="text-xs font-medium text-slate-600">Idempotency-Key</span>
            <CopyableId value={idempotencyKey} label="Idempotency-Key" full />
          </div>
          <button
            type="button"
            onClick={handleRegenerateKey}
            className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-medium text-slate-700 transition-colors duration-150 hover:bg-slate-50 active:scale-[0.99]"
          >
            <RefreshCw className="h-3.5 w-3.5 text-slate-500" strokeWidth={1.75} />
            <span>New Key</span>
          </button>
        </div>

        {/* Primary & Secondary Actions */}
        <div className="flex flex-wrap items-center gap-3 pt-1">
          <button
            type="submit"
            disabled={submitting || storming}
            className="inline-flex h-10 items-center gap-2 rounded-lg bg-[#2563EB] px-5 text-sm font-medium text-white shadow-sm transition-colors duration-150 hover:bg-blue-700 active:scale-[0.99] disabled:opacity-50"
          >
            <Send className="h-4 w-4" strokeWidth={1.75} />
            <span>{submitting ? 'Submitting...' : 'Submit Transfer'}</span>
          </button>

          <button
            type="button"
            onClick={() => void handleFire5xDuplicate()}
            disabled={submitting || storming}
            title="Sends 5 concurrent requests with the exact same Idempotency-Key to prove zero duplicate debit"
            className="inline-flex h-10 items-center gap-2 rounded-lg border border-amber-300 bg-[#FFFBEB] px-4 text-sm font-medium text-[#D97706] transition-colors duration-150 hover:bg-amber-100/80 active:scale-[0.99] disabled:opacity-50"
          >
            <Zap className="h-4 w-4" strokeWidth={1.75} />
            <span>{storming ? 'Firing 5x Parallel...' : 'Fire 5x Duplicate Requests'}</span>
          </button>
        </div>
      </form>

      {/* Single submit response banner */}
      {lastResult && (
        <div className="border-t border-slate-100 px-6 py-4">
          {lastResult.ok && lastResult.data ? (
            <div
              className={`rounded-xl border px-4 py-3.5 text-sm ${
                lastResult.status === 202 || lastResult.data.status === 'PENDING_VERIFY'
                  ? 'border-amber-200 bg-[#FFFBEB]'
                  : 'border-emerald-200 bg-[#ECFDF5]'
              }`}
            >
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-wrap items-center gap-2.5">
                  <StatusBadge status={lastResult.data.status} />
                  <span className="font-mono text-xs font-medium tabular-nums text-slate-700">
                    HTTP {lastResult.status}
                  </span>
                  <span className="font-mono text-xs tabular-nums text-slate-500">
                    {formatMs(lastResult.durationMs)}
                  </span>
                  {lastResult.idempotentReplayed && (
                    <span className="rounded-md border border-slate-200 bg-white px-2 py-0.5 font-mono text-[11px] text-slate-600">
                      Replayed
                    </span>
                  )}
                </div>

                <button
                  type="button"
                  onClick={() => onInspectXRay(lastResult.data!.transferId)}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 shadow-2xs transition-colors duration-150 hover:bg-slate-50"
                >
                  <span>Inspect in X-Ray</span>
                  <ArrowRight className="h-3.5 w-3.5" strokeWidth={1.75} />
                </button>
              </div>

              {(lastResult.status === 202 || lastResult.data.status === 'PENDING_VERIFY') && (
                <p className="mt-2 flex items-start gap-1.5 rounded-md bg-white/75 px-2.5 py-1.5 text-xs leading-relaxed text-amber-900 ring-1 ring-amber-200/80">
                  <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#D97706]" strokeWidth={1.75} />
                  <span>
                    Timeout does not mean failed — Core debit outcome is unknown. The Reconciler verifies by externalRef without risking a duplicate debit.
                  </span>
                </p>
              )}

              {lastResult.idempotentReplayed && (
                <p className="mt-2 flex items-start gap-1.5 rounded-md bg-white/75 px-2.5 py-1.5 text-xs leading-relaxed text-slate-700 ring-1 ring-emerald-200/80">
                  <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#059669]" strokeWidth={1.75} />
                  <span>
                    Served from idempotency cache (X-Idempotent-Replayed: true) — Core Banking was not debited a second time.
                  </span>
                </p>
              )}

              <div className="mt-3 flex flex-wrap items-center gap-3 text-xs text-slate-600">
                <span className="inline-flex items-center gap-1.5">
                  Transfer ID
                  <CopyableId value={lastResult.data.transferId} label="transferId" />
                </span>
                {lastResult.data.coreTxnId && (
                  <span className="inline-flex items-center gap-1.5">
                    Core Txn
                    <CopyableId value={lastResult.data.coreTxnId} label="coreTxnId" />
                  </span>
                )}
                <span className="inline-flex items-center gap-1.5">
                  Trace ID
                  <CopyableId value={lastResult.traceId} label="traceId" />
                </span>
              </div>
            </div>
          ) : (
            <ProblemBanner
              problem={lastResult.problem}
              status={lastResult.status}
              retryAfterSeconds={lastResult.retryAfterSeconds}
              onDismiss={() => setLastResult(null)}
            />
          )}
        </div>
      )}

      {/* 5x Duplicate Storm Results Table */}
      {stormRows.length > 0 && (
        <div className="border-t border-slate-100">
          <div className="flex flex-wrap items-center justify-between gap-2 bg-slate-50/80 px-6 py-3 text-xs">
            <span className="font-semibold text-slate-800">Duplicate Storm Verification (5 Parallel)</span>
            <span className="font-mono tabular-nums text-slate-600">
              {primaryCount} primary · {replayCount} replay · {conflictCount} in-progress (409)
            </span>
          </div>
          {stormBalanceDelta && (
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 bg-[#ECFDF5]/60 px-6 py-2.5 text-xs">
              <div className="flex flex-wrap items-center gap-2 font-mono tabular-nums text-slate-700">
                <span className="font-sans font-medium text-slate-600">
                  Source {maskAccount(stormBalanceDelta.accountNo)}:
                </span>
                <span>Before {formatMinorUnitsVnd(stormBalanceDelta.beforeMinor)}</span>
                <span className="text-slate-400">→</span>
                <span>After {formatMinorUnitsVnd(stormBalanceDelta.afterMinor)}</span>
                <span className="font-semibold text-slate-900">
                  (Delta: {formatMinorUnitsVnd(-stormBalanceDelta.debitedMinor)})
                </span>
              </div>
              {stormBalanceDelta.expectedSingleMinor !== null &&
              stormBalanceDelta.debitedMinor === stormBalanceDelta.expectedSingleMinor ? (
                <span className="inline-flex items-center gap-1 rounded-full border border-emerald-200 bg-white px-2.5 py-0.5 text-[11px] font-medium text-[#059669]">
                  <CheckCircle2 className="h-3.5 w-3.5" strokeWidth={1.75} />
                  <span>Verified: Core debited exactly once</span>
                </span>
              ) : stormBalanceDelta.debitedMinor === 0n ? (
                <span className="inline-flex items-center gap-1 rounded-full border border-slate-200 bg-white px-2.5 py-0.5 text-[11px] font-medium text-slate-600">
                  <span>Zero debit (replayed or rejected)</span>
                </span>
              ) : (
                <span className="inline-flex items-center gap-1 rounded-full border border-amber-200 bg-[#FFFBEB] px-2.5 py-0.5 text-[11px] font-medium text-[#D97706]">
                  <span>Balance changed by {formatMinorUnitsVnd(-stormBalanceDelta.debitedMinor)}</span>
                </span>
              )}
            </div>
          )}
          <div className="overflow-x-auto">
            <table className="w-full border-collapse text-left text-xs">
              <thead>
                <tr className="border-y border-slate-100 text-slate-500">
                  <th className="px-6 py-2.5 font-medium">Req</th>
                  <th className="px-4 py-2.5 font-medium">HTTP</th>
                  <th className="px-4 py-2.5 font-medium">Replayed</th>
                  <th className="px-4 py-2.5 font-medium">Outcome</th>
                  <th className="px-4 py-2.5 font-medium">Transfer ID</th>
                  <th className="px-6 py-2.5 text-right font-medium">Latency</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {stormRows.map((row) => (
                  <tr key={row.reqIndex} className="transition-colors duration-150 hover:bg-slate-50">
                    <td className="px-6 py-2.5 font-mono tabular-nums text-slate-500">
                      #{row.reqIndex}
                    </td>
                    <td className="px-4 py-2.5 font-mono font-semibold tabular-nums">
                      <span
                        className={
                          row.httpStatus === 200
                            ? 'text-[#059669]'
                            : row.httpStatus === 202 || row.httpStatus === 409
                              ? 'text-[#D97706]'
                              : 'text-[#DC2626]'
                        }
                      >
                        {row.httpStatus || 'ERR'}
                      </span>
                    </td>
                    <td className="px-4 py-2.5 font-mono text-slate-600">
                      {row.replayed ? 'true' : 'false'}
                    </td>
                    <td className="px-4 py-2.5">
                      <StatusBadge
                        status={row.transferStatus}
                        forceTone={row.httpStatus === 409 ? 'amber' : undefined}
                      />
                    </td>
                    <td className="px-4 py-2.5">
                      {row.transferId ? (
                        <div className="inline-flex items-center gap-2">
                          <CopyableId value={row.transferId} label="transferId" />
                          <button
                            type="button"
                            onClick={() => onInspectXRay(row.transferId!)}
                            className="font-medium text-[#2563EB] hover:underline"
                          >
                            X-Ray
                          </button>
                        </div>
                      ) : (
                        <span className="font-mono text-slate-400">{row.errorCode ?? '—'}</span>
                      )}
                    </td>
                    <td className="px-6 py-2.5 text-right font-mono tabular-nums text-slate-700">
                      {formatMs(row.durationMs)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </section>
  );
}
