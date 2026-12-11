import { ClipboardCheck, Landmark, Radio, Wallet } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { listCoreAccounts } from '../../lib/api/coreApi';
import type { ApprovalFormPreset, TransferFormPreset } from '../../lib/demoScenarios';
import { sumAmountsVnd } from '../../lib/format';
import type { SocketConnectionState } from '../../lib/ws/useNotificationSocket';
import type { CoreAccountResponse, ProblemDetail } from '../../types/api';
import { ScrollReveal } from '../motion/ScrollReveal';
import { SpotlightCard } from '../motion/SpotlightCard';
import { CoreAccountsStrip } from './CoreAccountsStrip';
import { LiveInboxPanel } from './LiveInboxPanel';
import { MakerCheckerPanel } from './MakerCheckerPanel';
import { TransferFormPanel } from './TransferFormPanel';

interface TransferStudioTabProps {
  actorId: string;
  transferPreset?: TransferFormPreset | null;
  approvalPreset?: ApprovalFormPreset | null;
  onTransferCreated: (transferId?: string) => void;
  onInspectXRay: (transferId: string) => void;
}

export function TransferStudioTab({
  actorId,
  transferPreset,
  approvalPreset,
  onTransferCreated,
  onInspectXRay,
}: TransferStudioTabProps) {
  const [accounts, setAccounts] = useState<CoreAccountResponse[]>([]);
  const [accountsLoading, setAccountsLoading] = useState(false);
  const [accountsError, setAccountsError] = useState<ProblemDetail | null>(null);
  const [pendingApprovalsCount, setPendingApprovalsCount] = useState(0);
  const [streamInfo, setStreamInfo] = useState<{
    socketState: SocketConnectionState;
    unreadCount: number;
  }>({ socketState: 'RECONNECTING', unreadCount: 0 });

  const loadAccounts = useCallback(async () => {
    setAccountsLoading(true);
    const res = await listCoreAccounts();
    if (res.ok && res.data) {
      setAccounts(res.data);
      setAccountsError(null);
    } else {
      setAccountsError(res.problem);
    }
    setAccountsLoading(false);
  }, []);

  useEffect(() => {
    void loadAccounts();
  }, [loadAccounts]);

  const handleTransferComplete = (transferId?: string) => {
    void loadAccounts();
    onTransferCreated(transferId);
  };

  const totalBalanceVnd =
    accounts.length > 0 ? sumAmountsVnd(accounts.map((a) => a.balance)) : '—';
  const activeAccountsCount = accounts.filter((a) => a.status === 'ACTIVE').length;
  const frozenAccountsCount = accounts.filter((a) => a.status === 'FROZEN').length;

  return (
    <div className="space-y-4 sm:space-y-6">
      {/* 4 Telemetry KPI Cards */}
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 sm:gap-4 xl:grid-cols-4">
        <ScrollReveal delayMs={0}>
          <SpotlightCard className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium text-zinc-400">Total System Liquidity</span>
              <div className="flex h-7 w-7 items-center justify-center rounded-md border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
                <Wallet className="h-3.5 w-3.5" strokeWidth={1.75} />
              </div>
            </div>
            <div className="mt-2.5 font-mono text-xl font-semibold tracking-tight tabular-nums text-zinc-100">
              {totalBalanceVnd}
            </div>
            <p className="mt-1 text-[11px] text-zinc-500">Conservation of money across Core ESB</p>
          </SpotlightCard>
        </ScrollReveal>

        <ScrollReveal delayMs={50}>
          <SpotlightCard className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium text-zinc-400">Active Ledger Vaults</span>
              <div className="flex h-7 w-7 items-center justify-center rounded-md border border-[#2b283b] bg-[#13111c] text-violet-300">
                <Landmark className="h-3.5 w-3.5" strokeWidth={1.75} />
              </div>
            </div>
            <div className="mt-2.5 flex items-baseline gap-2">
              <span className="font-mono text-2xl font-semibold tabular-nums text-zinc-100">
                {activeAccountsCount}
              </span>
              <span className="font-mono text-xs tabular-nums text-zinc-500">
                / {accounts.length} total
              </span>
            </div>
            <p className="mt-1 text-[11px] text-zinc-500">
              {frozenAccountsCount > 0
                ? `${frozenAccountsCount} account frozen`
                : 'All ledger accounts operational'}
            </p>
          </SpotlightCard>
        </ScrollReveal>

        <ScrollReveal delayMs={100}>
          <SpotlightCard className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium text-zinc-400">Pending Approvals (&gt; 50M)</span>
              <div className="flex h-7 w-7 items-center justify-center rounded-md border border-amber-500/25 bg-amber-500/10 text-amber-400">
                <ClipboardCheck className="h-3.5 w-3.5" strokeWidth={1.75} />
              </div>
            </div>
            <div className="mt-2.5 flex items-baseline gap-2">
              <span className="font-mono text-2xl font-semibold tabular-nums text-zinc-100">
                {pendingApprovalsCount}
              </span>
              <span
                className={`text-xs font-medium ${
                  pendingApprovalsCount > 0 ? 'text-amber-400' : 'text-emerald-400'
                }`}
              >
                {pendingApprovalsCount > 0 ? 'Awaiting Checker' : 'Queue clear'}
              </span>
            </div>
            <p className="mt-1 text-[11px] text-zinc-500">4-eyes Maker-Checker threshold: 50M VND</p>
          </SpotlightCard>
        </ScrollReveal>

        <ScrollReveal delayMs={150}>
          <SpotlightCard className="h-full rounded-xl border border-[#2b283b] bg-[#181622] p-4">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium text-zinc-400">STOMP Event Stream</span>
              <div
                className={`flex h-7 w-7 items-center justify-center rounded-md border ${
                  streamInfo.socketState === 'CONNECTED'
                    ? 'border-emerald-500/25 bg-emerald-500/10 text-emerald-400'
                    : streamInfo.socketState === 'RECONNECTING'
                      ? 'border-amber-500/25 bg-amber-500/10 text-amber-400'
                      : 'border-red-500/25 bg-red-500/10 text-red-400'
                }`}
              >
                <Radio className="h-3.5 w-3.5" strokeWidth={1.75} />
              </div>
            </div>
            <div className="mt-2.5 flex items-center gap-2">
              <span
                className={`h-2 w-2 rounded-full ${
                  streamInfo.socketState === 'CONNECTED'
                    ? 'bg-emerald-400'
                    : streamInfo.socketState === 'RECONNECTING'
                      ? 'bg-amber-400'
                      : 'bg-red-400'
                }`}
              />
              <span className="text-xl font-semibold text-zinc-100">
                {streamInfo.socketState === 'CONNECTED'
                  ? 'Connected'
                  : streamInfo.socketState === 'RECONNECTING'
                    ? 'Reconnecting'
                    : 'Disconnected'}
              </span>
            </div>
            <p className="mt-1 text-[11px] text-zinc-500">
              WebSocket WSS · <span className="font-mono tabular-nums">{streamInfo.unreadCount}</span> unread
            </p>
          </SpotlightCard>
        </ScrollReveal>
      </div>

      {/* Main 2-Column Workspace */}
      <div className="grid grid-cols-1 gap-6 xl:grid-cols-12">
        <div className="space-y-6 xl:col-span-7">
          <ScrollReveal delayMs={60}>
            <TransferFormPanel
              userId={actorId}
              accounts={accounts}
              scenarioPreset={transferPreset}
              onTransferComplete={handleTransferComplete}
              onInspectXRay={onInspectXRay}
            />
          </ScrollReveal>
          <ScrollReveal delayMs={120}>
            <CoreAccountsStrip
              accounts={accounts}
              loading={accountsLoading}
              error={accountsError}
              onRefresh={() => void loadAccounts()}
            />
          </ScrollReveal>
        </div>

        <div className="space-y-6 xl:col-span-5">
          <ScrollReveal delayMs={90}>
            <LiveInboxPanel
              userId={actorId}
              onInspectXRay={onInspectXRay}
              onTelemetryChange={setStreamInfo}
            />
          </ScrollReveal>
          <ScrollReveal delayMs={150}>
            <MakerCheckerPanel
              actorId={actorId}
              accounts={accounts}
              scenarioPreset={approvalPreset}
              onApprovalSettled={handleTransferComplete}
              onInspectXRay={onInspectXRay}
              onPendingCountChange={setPendingApprovalsCount}
            />
          </ScrollReveal>
        </div>
      </div>
    </div>
  );
}
