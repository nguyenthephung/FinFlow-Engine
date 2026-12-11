import { CreditCard, Eye, EyeOff, Landmark, LayoutGrid, List, RefreshCw } from 'lucide-react';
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

interface SpatialVaultCardProps {
  account: CoreAccountResponse;
  reveal: boolean;
}

function SpatialVaultCard({ account, reveal }: SpatialVaultCardProps) {
  const [tilt, setTilt] = useState({ rx: 0, ry: 0, gx: 50, gy: 50, active: false });

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.pointerType !== 'mouse') return;
    const rect = e.currentTarget.getBoundingClientRect();
    const px = (e.clientX - rect.left) / rect.width;
    const py = (e.clientY - rect.top) / rect.height;
    const ry = (px - 0.5) * 10;
    const rx = (0.5 - py) * 10;
    setTilt({ rx, ry, gx: px * 100, gy: py * 100, active: true });
  };

  const handlePointerLeave = () => {
    setTilt({ rx: 0, ry: 0, gx: 50, gy: 50, active: false });
  };

  const isFrozen = account.status === 'FROZEN';

  return (
    <div style={{ perspective: '900px' }}>
      <div
        onPointerMove={handlePointerMove}
        onPointerLeave={handlePointerLeave}
        style={{
          transform: `rotateX(${tilt.rx.toFixed(2)}deg) rotateY(${tilt.ry.toFixed(2)}deg)`,
          transition: tilt.active
            ? 'transform 60ms linear'
            : 'transform 280ms cubic-bezier(0.22, 1, 0.36, 1)',
        }}
        className={`relative overflow-hidden rounded-xl border p-4 ${
          isFrozen
            ? 'border-red-500/30 bg-[#1c131b]'
            : 'border-[#2b283b] bg-[#13111c] hover:border-[#3d3854]'
        }`}
      >
        {/* Dynamic specular light sheen following pointer */}
        <div
          aria-hidden="true"
          style={{
            opacity: tilt.active ? 0.14 : 0,
            background: `radial-gradient(240px circle at ${tilt.gx}% ${tilt.gy}%, rgba(255,255,255,0.65), transparent 70%)`,
          }}
          className="pointer-events-none absolute inset-0 transition-opacity duration-200"
        />

        <div className="relative flex flex-wrap items-center justify-between gap-2">
          <div className="inline-flex min-w-0 items-center gap-2">
            <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-md border border-zinc-700/80 bg-zinc-900 text-zinc-300">
              <CreditCard className="h-3.5 w-3.5" strokeWidth={1.75} />
            </div>
            <span className="truncate font-mono text-xs font-medium tracking-wider text-zinc-300">
              {maskAccount(account.accountNo, reveal)}
            </span>
          </div>
          <StatusBadge status={account.status} />
        </div>

        <div className="relative mt-4">
          <div className="text-[11px] font-medium text-zinc-500">{account.ownerName}</div>
          <div className="mt-0.5 text-right font-mono text-lg font-semibold tracking-tight tabular-nums text-zinc-100">
            {formatVnd(account.balance)}
          </div>
        </div>
      </div>
    </div>
  );
}

export function CoreAccountsStrip({
  accounts,
  loading,
  error,
  onRefresh,
}: CoreAccountsStripProps) {
  const [revealAccounts, setRevealAccounts] = useState(false);
  const [viewMode, setViewMode] = useState<'cards' | 'table'>('cards');

  return (
    <section className="rounded-xl border border-[#2b283b] bg-[#181622]">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#2b283b] px-4 py-3.5 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-[#2b283b] bg-[#13111c] text-violet-300">
            <Landmark className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <h2 className="text-sm font-semibold text-zinc-100">Core Ledger Vaults</h2>
            <p className="text-xs text-zinc-400">Live ACID double-entry balances from Core ESB</p>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="inline-flex rounded-lg border border-[#2b283b] bg-[#13111c] p-0.5">
            <button
              type="button"
              onClick={() => setViewMode('cards')}
              aria-label="3D cards view"
              className={`inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs font-medium transition-colors duration-150 ${
                viewMode === 'cards'
                  ? 'bg-[#2a273b] text-zinc-100'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <LayoutGrid className="h-3.5 w-3.5" strokeWidth={1.75} />
              <span>3D Cards</span>
            </button>
            <button
              type="button"
              onClick={() => setViewMode('table')}
              aria-label="Table view"
              className={`inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs font-medium transition-colors duration-150 ${
                viewMode === 'table'
                  ? 'bg-[#2a273b] text-zinc-100'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <List className="h-3.5 w-3.5" strokeWidth={1.75} />
              <span>Table</span>
            </button>
          </div>

          <button
            type="button"
            onClick={() => setRevealAccounts((v) => !v)}
            className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-[#2b283b] bg-[#13111c] px-3 text-xs font-medium text-zinc-300 transition-colors duration-150 hover:border-[#3d3854] hover:text-zinc-100"
          >
            {revealAccounts ? (
              <EyeOff className="h-3.5 w-3.5 text-zinc-400" strokeWidth={1.75} />
            ) : (
              <Eye className="h-3.5 w-3.5 text-zinc-400" strokeWidth={1.75} />
            )}
            <span>{revealAccounts ? 'Mask' : 'Reveal'}</span>
          </button>

          <button
            type="button"
            onClick={onRefresh}
            disabled={loading}
            className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-[#2b283b] bg-[#13111c] px-3 text-xs font-medium text-zinc-300 transition-colors duration-150 hover:border-[#3d3854] hover:text-zinc-100 disabled:opacity-50"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 text-zinc-400 ${loading ? 'animate-spin' : ''}`}
              strokeWidth={1.75}
            />
            <span>Refresh</span>
          </button>
        </div>
      </div>

      {error && (
        <div className="px-5 pt-4">
          <ProblemBanner problem={error} />
        </div>
      )}

      {accounts.length === 0 ? (
        <div className="px-6 py-10 text-center">
          <div className="mx-auto flex max-w-xs flex-col items-center gap-2">
            <div className="flex h-10 w-10 items-center justify-center rounded-full border border-zinc-800 bg-zinc-900 text-zinc-500">
              <Landmark className="h-5 w-5" strokeWidth={1.5} />
            </div>
            <p className="text-sm font-medium text-zinc-300">
              {loading ? 'Loading core accounts...' : 'No core accounts available'}
            </p>
            <p className="text-xs text-zinc-500">
              Ensure the core banking service is running, then click Refresh.
            </p>
          </div>
        </div>
      ) : viewMode === 'cards' ? (
        <div className="grid grid-cols-1 gap-3.5 p-4 sm:grid-cols-2 sm:p-5">
          {accounts.map((acc) => (
            <SpatialVaultCard key={acc.accountNo} account={acc} reveal={revealAccounts} />
          ))}
        </div>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full border-collapse text-left text-sm whitespace-nowrap">
            <thead>
              <tr className="border-b border-zinc-800/80 bg-zinc-950/60 text-xs font-medium text-zinc-400">
                <th className="px-4 py-3 font-medium sm:px-5">Account Number</th>
                <th className="px-4 py-3 font-medium">Account Holder</th>
                <th className="px-4 py-3 font-medium">Status</th>
                <th className="px-4 py-3 text-right font-medium sm:px-5">Available Balance</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-zinc-800/70">
              {accounts.map((acc) => (
                <tr
                  key={acc.accountNo}
                  className="transition-colors duration-150 hover:bg-zinc-900/60"
                >
                  <td className="px-4 py-3 font-mono text-xs font-medium text-zinc-200 sm:px-5">
                    {maskAccount(acc.accountNo, revealAccounts)}
                  </td>
                  <td className="px-4 py-3 text-sm text-zinc-300">{acc.ownerName}</td>
                  <td className="px-4 py-3">
                    <StatusBadge status={acc.status} />
                  </td>
                  <td className="px-4 py-3 text-right font-mono text-sm font-semibold tabular-nums text-zinc-100 sm:px-5">
                    {formatVnd(acc.balance)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
