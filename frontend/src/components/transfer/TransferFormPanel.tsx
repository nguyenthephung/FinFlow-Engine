import { ArrowRight, ArrowRightLeft, CheckCircle2, Info, RefreshCw, Send, Zap } from 'lucide-react';
import { useEffect, useState } from 'react';
import { listCoreAccounts } from '../../lib/api/coreApi';
import { createTransfer } from '../../lib/api/paymentApi';
import type { TransferFormPreset } from '../../lib/demoScenarios';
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
    <section className="rounded-xl border border-zinc-800/90 bg-[#111115]">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-zinc-800/80 px-4 py-3.5 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
            <ArrowRightLeft className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-sm font-semibold text-zinc-100">Execute Internal Transfer</h2>
              <span className="rounded border border-zinc-800 bg-zinc-900 px-2 py-0.5 font-mono text-[11px] text-zinc-400">
                POST /api/v1/transfers
              </span>
            </div>
            <p className="text-xs text-zinc-400">
              Split TX1 / HTTP / TX2 synchronous settlement protected by idempotency keys
            </p>
          </div>
        </div>
        <span className="rounded-md border border-zinc-800 bg-zinc-900/90 px-2.5 py-1 text-xs text-zinc-400">
          Initiator: <span className="font-mono font-medium text-zinc-200">{userId}</span>
        </span>
      </div>

      <form onSubmit={(e) => void handleSubmitTransfer(e)} className="space-y-4 p-4 sm:p-5">
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <label htmlFor="from-account" className="block text-xs font-medium text-zinc-300">
              Source Account
            </label>
            <select
              id="from-account"
              value={fromAccount}
              onChange={(e) => setFromAccount(e.target.value)}
              className="h-10 w-full rounded-lg border border-zinc-800 bg-zinc-950 px-3 font-mono text-xs text-zinc-100 transition-colors duration-150 hover:border-zinc-700"
            >
              {accountOptions.map((acc) => (
                <option key={acc.accountNo} value={acc.accountNo}>
                  {maskAccount(acc.accountNo)} — {acc.ownerName} ({acc.status})
                </option>
              ))}
            </select>
          </div>

          <div className="space-y-1.5">
            <label htmlFor="to-account" className="block text-xs font-medium text-zinc-300">
              Destination Account
            </label>
            <select
              id="to-account"
              value={toAccount}
              onChange={(e) => setToAccount(e.target.value)}
              className="h-10 w-full rounded-lg border border-zinc-800 bg-zinc-950 px-3 font-mono text-xs text-zinc-100 transition-colors duration-150 hover:border-zinc-700"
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
            <div className="flex flex-wrap items-center justify-between gap-1">
              <label htmlFor="transfer-amount" className="text-xs font-medium text-zinc-300">
                Transfer Amount (VND)
              </label>
              <span className="font-mono text-xs font-medium tabular-nums text-emerald-400">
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
              className="h-10 w-full rounded-lg border border-zinc-800 bg-zinc-950 px-3.5 text-right font-mono text-sm font-medium tabular-nums text-zinc-100 transition-colors duration-150 hover:border-zinc-700"
            />
            {aboveMakerThreshold && (
              <p className="text-xs text-amber-400">
                Exceeds 50,000,000 VND — direct transfer requires dual approval via the Approval Queue.
              </p>
            )}
          </div>

          <div className="space-y-1.5">
            <label htmlFor="transfer-desc" className="block text-xs font-medium text-zinc-300">
              Payment Memo
            </label>
            <input
              id="transfer-desc"
              type="text"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              maxLength={255}
              placeholder="Optional reference note"
              className="h-10 w-full rounded-lg border border-zinc-800 bg-zinc-950 px-3.5 text-sm text-zinc-100 transition-colors duration-150 hover:border-zinc-700"
            />
          </div>
        </div>

        {/* Idempotency-Key control bar */}
        <div className="flex flex-wrap items-center justify-between gap-2.5 rounded-lg border border-zinc-800/90 bg-zinc-950/70 px-3.5 py-2.5 sm:gap-3 sm:px-4">
          <div className="flex min-w-0 flex-1 flex-wrap items-center gap-2">
            <span className="shrink-0 text-xs font-medium text-zinc-400">Idempotency-Key</span>
            <CopyableId value={idempotencyKey} label="Idempotency-Key" full />
          </div>
          <button
            type="button"
            onClick={handleRegenerateKey}
            className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-900 px-3 text-xs font-medium text-zinc-200 transition-colors duration-150 hover:border-zinc-700 hover:bg-zinc-800 active:scale-[0.99]"
          >
            <RefreshCw className="h-3.5 w-3.5 text-zinc-400" strokeWidth={1.75} />
            <span>New Key</span>
          </button>
        </div>

        {/* Primary & Secondary Actions */}
        <div className="flex flex-col gap-2.5 pt-1 sm:flex-row sm:flex-wrap sm:items-center sm:gap-3">
          <button
            type="submit"
            disabled={submitting || storming}
            className="inline-flex h-10 w-full items-center justify-center gap-2 rounded-lg bg-emerald-500 px-5 text-sm font-semibold text-zinc-950 transition-colors duration-150 hover:bg-emerald-400 active:scale-[0.99] disabled:opacity-50 sm:w-auto"
          >
            <Send className="h-4 w-4" strokeWidth={2} />
            <span>{submitting ? 'Submitting...' : 'Submit Transfer'}</span>
          </button>

          <button
            type="button"
            onClick={() => void handleFire5xDuplicate()}
            disabled={submitting || storming}
            title="Sends 5 concurrent requests with the exact same Idempotency-Key to prove zero duplicate debit"
            className="inline-flex h-10 w-full items-center justify-center gap-2 rounded-lg border border-amber-500/35 bg-amber-500/12 px-4 text-sm font-medium text-amber-300 transition-colors duration-150 hover:bg-amber-500/20 active:scale-[0.99] disabled:opacity-50 sm:w-auto"
          >
            <Zap className="h-4 w-4" strokeWidth={1.75} />
            <span>{storming ? 'Firing 5x Parallel...' : 'Fire 5x Duplicate Requests'}</span>
          </button>
        </div>
      </form>

      {/* Single submit response banner */}
      {lastResult && (
        <div className="border-t border-zinc-800/80 px-4 py-4 sm:px-5">
          {lastResult.ok && lastResult.data ? (
            <div
              className={`rounded-xl border px-4 py-3.5 text-sm ${
                lastResult.status === 202 || lastResult.data.status === 'PENDING_VERIFY'
                  ? 'border-amber-500/30 bg-amber-950/30'
                  : 'border-emerald-500/30 bg-emerald-950/25'
              }`}
            >
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-wrap items-center gap-2.5">
                  <StatusBadge status={lastResult.data.status} />
                  <span className="font-mono text-xs font-medium tabular-nums text-zinc-200">
                    HTTP {lastResult.status}
                  </span>
                  <span className="font-mono text-xs tabular-nums text-zinc-400">
                    {formatMs(lastResult.durationMs)}
                  </span>
                  {lastResult.idempotentReplayed && (
                    <span className="rounded border border-zinc-700 bg-zinc-900 px-2 py-0.5 font-mono text-[11px] text-emerald-300">
                      Replayed
                    </span>
                  )}
                </div>

                <button
                  type="button"
                  onClick={() => onInspectXRay(lastResult.data!.transferId)}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-zinc-700 bg-zinc-900 px-3 py-1.5 text-xs font-medium text-zinc-200 transition-colors duration-150 hover:border-zinc-600 hover:bg-zinc-800"
                >
                  <span>Inspect in X-Ray</span>
                  <ArrowRight className="h-3.5 w-3.5" strokeWidth={1.75} />
                </button>
              </div>

              {(lastResult.status === 202 || lastResult.data.status === 'PENDING_VERIFY') && (
                <p className="mt-2 flex items-start gap-1.5 rounded border border-amber-500/25 bg-zinc-950/75 px-2.5 py-1.5 text-xs leading-relaxed text-amber-200">
                  <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-amber-400" strokeWidth={1.75} />
                  <span>
                    Timeout does not mean failed — Core debit outcome is unknown. The Reconciler verifies by externalRef without risking a duplicate debit.
                  </span>
                </p>
              )}

              {lastResult.idempotentReplayed && (
                <p className="mt-2 flex items-start gap-1.5 rounded border border-emerald-500/25 bg-zinc-950/75 px-2.5 py-1.5 text-xs leading-relaxed text-zinc-300">
                  <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-400" strokeWidth={1.75} />
                  <span>
                    Served from idempotency cache (X-Idempotent-Replayed: true) — Core Banking was not debited a second time.
                  </span>
                </p>
              )}

              <div className="mt-3 flex flex-wrap items-center gap-3 text-xs text-zinc-400">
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
        <div className="border-t border-zinc-800/80">
          <div className="flex flex-wrap items-center justify-between gap-2 bg-zinc-950/70 px-4 py-3 text-xs sm:px-5">
            <span className="font-semibold text-zinc-200">Duplicate Storm Verification (5 Parallel)</span>
            <span className="font-mono tabular-nums text-zinc-400">
              {primaryCount} primary · {replayCount} replay · {conflictCount} in-progress (409)
            </span>
          </div>
          {stormBalanceDelta && (
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-zinc-800/80 bg-emerald-950/20 px-4 py-2.5 text-xs sm:px-5">
              <div className="flex flex-wrap items-center gap-2 font-mono tabular-nums text-zinc-300">
                <span className="font-sans font-medium text-zinc-400">
                  Source {maskAccount(stormBalanceDelta.accountNo)}:
                </span>
                <span>Before {formatMinorUnitsVnd(stormBalanceDelta.beforeMinor)}</span>
                <span className="text-zinc-500">→</span>
                <span>After {formatMinorUnitsVnd(stormBalanceDelta.afterMinor)}</span>
                <span className="font-semibold text-zinc-100">
                  (Delta: {formatMinorUnitsVnd(-stormBalanceDelta.debitedMinor)})
                </span>
              </div>
              {stormBalanceDelta.expectedSingleMinor !== null &&
              stormBalanceDelta.debitedMinor === stormBalanceDelta.expectedSingleMinor ? (
                <span className="inline-flex items-center gap-1 rounded border border-emerald-500/30 bg-emerald-500/12 px-2.5 py-0.5 text-[11px] font-medium text-emerald-300">
                  <CheckCircle2 className="h-3.5 w-3.5" strokeWidth={1.75} />
                  <span>Verified: Core debited exactly once</span>
                </span>
              ) : stormBalanceDelta.debitedMinor === 0n ? (
                <span className="inline-flex items-center gap-1 rounded border border-zinc-700 bg-zinc-900 px-2.5 py-0.5 text-[11px] font-medium text-zinc-300">
                  <span>Zero debit (replayed or rejected)</span>
                </span>
              ) : (
                <span className="inline-flex items-center gap-1 rounded border border-amber-500/30 bg-amber-500/12 px-2.5 py-0.5 text-[11px] font-medium text-amber-300">
                  <span>Balance changed by {formatMinorUnitsVnd(-stormBalanceDelta.debitedMinor)}</span>
                </span>
              )}
            </div>
          )}
          <div className="overflow-x-auto">
            <table className="w-full border-collapse text-left text-xs whitespace-nowrap">
              <thead>
                <tr className="border-y border-zinc-800/80 text-zinc-400">
                  <th className="px-4 py-2.5 font-medium sm:px-5">Req</th>
                  <th className="px-3 py-2.5 font-medium sm:px-4">HTTP</th>
                  <th className="px-3 py-2.5 font-medium sm:px-4">Replayed</th>
                  <th className="px-3 py-2.5 font-medium sm:px-4">Outcome</th>
                  <th className="px-3 py-2.5 font-medium sm:px-4">Transfer ID</th>
                  <th className="px-4 py-2.5 text-right font-medium sm:px-5">Latency</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-zinc-800/70">
                {stormRows.map((row) => (
                  <tr key={row.reqIndex} className="transition-colors duration-150 hover:bg-zinc-900/60">
                    <td className="px-4 py-2.5 font-mono tabular-nums text-zinc-400 sm:px-5">
                      #{row.reqIndex}
                    </td>
                    <td className="px-3 py-2.5 font-mono font-semibold tabular-nums sm:px-4">
                      <span
                        className={
                          row.httpStatus === 200
                            ? 'text-emerald-400'
                            : row.httpStatus === 202 || row.httpStatus === 409
                              ? 'text-amber-400'
                              : 'text-red-400'
                        }
                      >
                        {row.httpStatus || 'ERR'}
                      </span>
                    </td>
                    <td className="px-3 py-2.5 font-mono text-zinc-300 sm:px-4">
                      {row.replayed ? 'true' : 'false'}
                    </td>
                    <td className="px-3 py-2.5 sm:px-4">
                      <StatusBadge
                        status={row.transferStatus}
                        forceTone={row.httpStatus === 409 ? 'amber' : undefined}
                      />
                    </td>
                    <td className="px-3 py-2.5 sm:px-4">
                      {row.transferId ? (
                        <div className="inline-flex items-center gap-2">
                          <CopyableId value={row.transferId} label="transferId" />
                          <button
                            type="button"
                            onClick={() => onInspectXRay(row.transferId!)}
                            className="font-medium text-emerald-400 hover:underline"
                          >
                            X-Ray
                          </button>
                        </div>
                      ) : (
                        <span className="font-mono text-zinc-500">{row.errorCode ?? '—'}</span>
                      )}
                    </td>
                    <td className="px-4 py-2.5 text-right font-mono tabular-nums text-zinc-300 sm:px-5">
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
