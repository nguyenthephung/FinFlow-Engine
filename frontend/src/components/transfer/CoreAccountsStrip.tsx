import { Eye, EyeOff, Landmark, RefreshCw } from 'lucide-react';
import { useState } from 'react';
import { formatVnd, maskAccount } from '../../lib/format';
import type { CoreAccountResponse, ProblemDetail } from '../../types/api';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

interface CoreAccountsStripProps {
  accounts: CoreAccountResponse[];
  loading: boolean;
  error: ProblemDetail | null;
  onRefresh: () => void;
}

export function CoreAccountsStrip({
  accounts,
  loading,
  error,
  onRefresh,
}: CoreAccountsStripProps) {
  const [revealAccounts, setRevealAccounts] = useState(false);

  return (
    <section className="rounded-xl border border-slate-200 bg-white shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
            <Landmark className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div>
            <h2 className="text-sm font-semibold text-slate-900">Core Ledger Accounts</h2>
            <p className="text-xs text-slate-500">Live ACID balances from core banking</p>
          </div>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => setRevealAccounts((v) => !v)}
            className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-medium text-slate-700 transition-colors duration-150 hover:bg-slate-50"
          >
            {revealAccounts ? (
              <EyeOff className="h-3.5 w-3.5 text-slate-500" strokeWidth={1.75} />
            ) : (
              <Eye className="h-3.5 w-3.5 text-slate-500" strokeWidth={1.75} />
            )}
            <span>{revealAccounts ? 'Mask numbers' : 'Reveal numbers'}</span>
          </button>
          <button
            type="button"
            onClick={onRefresh}
            disabled={loading}
            className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-medium text-slate-700 transition-colors duration-150 hover:bg-slate-50 disabled:opacity-50"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 text-slate-500 ${loading ? 'animate-spin' : ''}`}
              strokeWidth={1.75}
            />
            <span>Refresh</span>
          </button>
        </div>
      </div>

      {error && (
        <div className="px-6 pt-4">
          <ProblemBanner problem={error} />
        </div>
      )}

      <div className="overflow-x-auto">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-slate-100 bg-slate-50/70 text-xs font-medium text-slate-500">
              <th className="px-6 py-3 font-medium">Account Number</th>
              <th className="px-4 py-3 font-medium">Account Holder</th>
              <th className="px-4 py-3 font-medium">Status</th>
              <th className="px-6 py-3 text-right font-medium">Available Balance</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {accounts.length === 0 ? (
              <tr>
                <td colSpan={4} className="px-6 py-10 text-center">
                  <div className="mx-auto flex max-w-xs flex-col items-center gap-2">
                    <div className="flex h-10 w-10 items-center justify-center rounded-full bg-slate-100 text-slate-400">
                      <Landmark className="h-5 w-5" strokeWidth={1.5} />
                    </div>
                    <p className="text-sm font-medium text-slate-700">
                      {loading ? 'Loading core accounts...' : 'No core accounts available'}
                    </p>
                    <p className="text-xs text-slate-500">
                      Ensure the core banking service is running, then click Refresh.
                    </p>
                  </div>
                </td>
              </tr>
            ) : (
              accounts.map((acc) => (
                <tr
                  key={acc.accountNo}
                  className="transition-colors duration-150 hover:bg-slate-50/80"
                >
                  <td className="px-6 py-3 font-mono text-xs font-medium text-slate-800">
                    {maskAccount(acc.accountNo, revealAccounts)}
                  </td>
                  <td className="px-4 py-3 text-sm text-slate-700">{acc.ownerName}</td>
                  <td className="px-4 py-3">
                    <StatusBadge status={acc.status} />
                  </td>
                  <td className="px-6 py-3 text-right font-mono text-sm font-semibold tabular-nums text-slate-900">
                    {formatVnd(acc.balance)}
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </section>
  );
}
