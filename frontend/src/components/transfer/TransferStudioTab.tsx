import { ClipboardCheck, Landmark, Radio, Wallet } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { listCoreAccounts } from '../../lib/api/coreApi';
import { sumAmountsVnd } from '../../lib/format';
import type { SocketConnectionState } from '../../lib/ws/useNotificationSocket';
import type { CoreAccountResponse, ProblemDetail } from '../../types/api';
import type { ApprovalFormPreset, TransferFormPreset } from '../../lib/demoScenarios';
import { CoreAccountsStrip } from './CoreAccountsStrip';
import { LiveInboxPanel } from './LiveInboxPanel';
import { MakerCheckerPanel } from './MakerCheckerPanel';
import { TransferFormPanel } from './TransferFormPanel';

interface TransferStudioTabProps {
  actorId: string;
  transferPreset?: TransferFormPreset | null;
  approvalPreset?: ApprovalFormPreset | null;
  onTransferCreated: (transferId: string) => void;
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
    if (transferId) {
      onTransferCreated(transferId);
    }
  };

  const totalBalanceVnd =
    accounts.length > 0 ? sumAmountsVnd(accounts.map((a) => a.balance)) : '—';
  const activeAccountsCount = accounts.filter((a) => a.status === 'ACTIVE').length;
  const frozenAccountsCount = accounts.filter((a) => a.status === 'FROZEN').length;

  return (
    <div className="space-y-6">
      {/* 4 Commercial KPI Cards */}
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
          <div className="flex items-center justify-between">
            <span className="text-xs font-medium text-slate-500">Total System Balance</span>
            <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-blue-50 text-[#2563EB]">
              <Wallet className="h-4 w-4" strokeWidth={1.75} />
            </div>
          </div>
          <div className="mt-3 font-mono text-xl font-semibold tracking-tight tabular-nums text-slate-900">
            {totalBalanceVnd}
          </div>
          <p className="mt-1 text-xs text-slate-500">Exact sum across all core ledger accounts</p>
        </div>

        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
          <div className="flex items-center justify-between">
            <span className="text-xs font-medium text-slate-500">Active Accounts</span>
            <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-[#ECFDF5] text-[#059669]">
              <Landmark className="h-4 w-4" strokeWidth={1.75} />
            </div>
          </div>
          <div className="mt-3 flex items-baseline gap-2">
            <span className="font-mono text-2xl font-semibold tabular-nums text-slate-900">
              {activeAccountsCount}
            </span>
            <span className="font-mono text-sm tabular-nums text-slate-400">
              / {accounts.length} total
            </span>
          </div>
          <p className="mt-1 text-xs text-slate-500">
            {frozenAccountsCount > 0
              ? `${frozenAccountsCount} account currently frozen`
              : 'All ledger accounts operational'}
          </p>
        </div>

        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
          <div className="flex items-center justify-between">
            <span className="text-xs font-medium text-slate-500">Pending Approvals (&gt; 50M)</span>
            <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-[#FFFBEB] text-[#D97706]">
              <ClipboardCheck className="h-4 w-4" strokeWidth={1.75} />
            </div>
          </div>
          <div className="mt-3 flex items-baseline gap-2">
            <span className="font-mono text-2xl font-semibold tabular-nums text-slate-900">
              {pendingApprovalsCount}
            </span>
            <span className="text-xs font-medium text-[#D97706]">
              {pendingApprovalsCount > 0 ? 'Awaiting Checker' : 'Queue clear'}
            </span>
          </div>
          <p className="mt-1 text-xs text-slate-500">4-eyes Maker-Checker threshold: 50M VND</p>
        </div>

        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
          <div className="flex items-center justify-between">
            <span className="text-xs font-medium text-slate-500">Real-Time Connection</span>
            <div
              className={`flex h-8 w-8 items-center justify-center rounded-lg ${
                streamInfo.socketState === 'CONNECTED'
                  ? 'bg-[#ECFDF5] text-[#059669]'
                  : streamInfo.socketState === 'RECONNECTING'
                    ? 'bg-[#FFFBEB] text-[#D97706]'
                    : 'bg-[#FEF2F2] text-[#DC2626]'
              }`}
            >
              <Radio className="h-4 w-4" strokeWidth={1.75} />
            </div>
          </div>
          <div className="mt-3 flex items-center gap-2">
            <span
              className={`h-2 w-2 rounded-full ${
                streamInfo.socketState === 'CONNECTED'
                  ? 'bg-emerald-500'
                  : streamInfo.socketState === 'RECONNECTING'
                    ? 'bg-amber-500'
                    : 'bg-red-500'
              }`}
            />
            <span className="text-xl font-semibold text-slate-900">
              {streamInfo.socketState === 'CONNECTED'
                ? 'Connected'
                : streamInfo.socketState === 'RECONNECTING'
                  ? 'Reconnecting'
                  : 'Disconnected'}
            </span>
          </div>
          <p className="mt-1 text-xs text-slate-500">
            WebSocket STOMP · <span className="font-mono tabular-nums">{streamInfo.unreadCount}</span> unread
          </p>
        </div>
      </div>

      {/* Main 2-Column Workspace */}
      <div className="grid grid-cols-1 gap-6 xl:grid-cols-12">
        <div className="space-y-6 xl:col-span-7">
          <TransferFormPanel
            userId={actorId}
            accounts={accounts}
            scenarioPreset={transferPreset}
            onTransferComplete={handleTransferComplete}
            onInspectXRay={onInspectXRay}
          />
          <CoreAccountsStrip
            accounts={accounts}
            loading={accountsLoading}
            error={accountsError}
            onRefresh={() => void loadAccounts()}
          />
        </div>

        <div className="space-y-6 xl:col-span-5">
          <LiveInboxPanel
            userId={actorId}
            onInspectXRay={onInspectXRay}
            onTelemetryChange={setStreamInfo}
          />
          <MakerCheckerPanel
            actorId={actorId}
            accounts={accounts}
            scenarioPreset={approvalPreset}
            onApprovalSettled={handleTransferComplete}
            onInspectXRay={onInspectXRay}
            onPendingCountChange={setPendingApprovalsCount}
          />
        </div>
      </div>
    </div>
  );
}
