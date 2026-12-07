import {
  ArrowLeftRight,
  BookOpen,
  Flame,
  Landmark,
  ScanSearch,
  ShieldCheck,
  UserCircle2,
} from 'lucide-react';
import { useState } from 'react';
import { AuditEodTab } from './components/audit/AuditEodTab';
import { ChaosResilienceTab } from './components/chaos/ChaosResilienceTab';
import { DemoPlaybookDrawer } from './components/shared/DemoPlaybookDrawer';
import {
  DEMO_SCENARIOS,
  type ApprovalFormPreset,
  type ChaosFormPreset,
  type PlaybookScenario,
  type TransferFormPreset,
} from './lib/demoScenarios';
import { ServiceHealthBar } from './components/shared/ServiceHealthBar';
import { TransferStudioTab } from './components/transfer/TransferStudioTab';
import { TransactionXRayTab } from './components/xray/TransactionXRayTab';

type TabKey = 'transfer' | 'chaos' | 'xray' | 'audit';
type RoleKey = 'USER' | 'MAKER' | 'CHECKER';

interface TabItem {
  key: TabKey;
  label: string;
  pageTitle: string;
  pageSubtitle: string;
  icon: typeof ArrowLeftRight;
}

const TABS: TabItem[] = [
  {
    key: 'transfer',
    label: 'Internal Transfers',
    pageTitle: 'Internal Transfers & Approvals',
    pageSubtitle: 'Execute instant transfers, test idempotency, monitor live notifications, and manage >50M dual approvals',
    icon: ArrowLeftRight,
  },
  {
    key: 'chaos',
    label: 'Chaos & Resilience',
    pageTitle: 'Chaos & Resilience Control',
    pageSubtitle: 'Inject downstream Core ESB faults, inspect Circuit Breaker telemetry, and trigger recovery workflows',
    icon: Flame,
  },
  {
    key: 'xray',
    label: 'Transaction X-Ray',
    pageTitle: 'Transaction X-Ray',
    pageSubtitle: 'Correlate a single transfer across Payment, Core Ledger, Outbox, Notification, and Audit WORM',
    icon: ScanSearch,
  },
  {
    key: 'audit',
    label: 'Audit & EOD Recon',
    pageTitle: 'Audit Trail & EOD Reconciliation',
    pageSubtitle: 'Verify cryptographic SHA-256 WORM hash chains and resolve daily T+0 settlement discrepancies',
    icon: ShieldCheck,
  },
];

const ROLE_PRESETS: Array<{ key: RoleKey; label: string; defaultId: string }> = [
  { key: 'USER', label: 'User', defaultId: 'user-001' },
  { key: 'MAKER', label: 'Maker', defaultId: 'maker-01' },
  { key: 'CHECKER', label: 'Checker', defaultId: 'checker-01' },
];

export default function App() {
  const [activeTab, setActiveTab] = useState<TabKey>('transfer');
  const [activeRole, setActiveRole] = useState<RoleKey>('USER');
  const [actorId, setActorId] = useState('user-001');
  const [xrayTransferId, setXrayTransferId] = useState('');
  const [sessionTransferIds, setSessionTransferIds] = useState<string[]>([]);

  // Guided Demo Playbook state
  const [playbookOpen, setPlaybookOpen] = useState(false);
  const [activeScenarioId, setActiveScenarioId] = useState<string | null>(null);
  const [presetNonce, setPresetNonce] = useState(0);
  const [transferPreset, setTransferPreset] = useState<TransferFormPreset | null>(null);
  const [approvalPreset, setApprovalPreset] = useState<ApprovalFormPreset | null>(null);
  const [chaosPreset, setChaosPreset] = useState<ChaosFormPreset | null>(null);

  const handleSelectScenario = (scenario: PlaybookScenario) => {
    const nextNonce = presetNonce + 1;
    setPresetNonce(nextNonce);
    setActiveScenarioId(scenario.id);
    setActiveTab(scenario.targetTab);

    if (scenario.role) {
      setActiveRole(scenario.role);
    }
    if (scenario.actorId) {
      setActorId(scenario.actorId);
    }
    if (scenario.transferPreset) {
      setTransferPreset({ ...scenario.transferPreset, nonce: nextNonce });
    }
    if (scenario.approvalPreset) {
      setApprovalPreset({ ...scenario.approvalPreset, nonce: nextNonce });
    }
    if (scenario.chaosPreset) {
      setChaosPreset({ ...scenario.chaosPreset, nonce: nextNonce });
    }
    setPlaybookOpen(false);
  };

  const activeScenario = DEMO_SCENARIOS.find((s) => s.id === activeScenarioId) ?? null;

  const handleRoleChange = (role: RoleKey) => {
    setActiveRole(role);
    const preset = ROLE_PRESETS.find((r) => r.key === role);
    if (preset) {
      setActorId(preset.defaultId);
    }
  };

  const handleTransferCreated = (transferId: string) => {
    setSessionTransferIds((prev) =>
      prev.includes(transferId) ? prev : [transferId, ...prev].slice(0, 20),
    );
  };

  const handleInspectXRay = (transferId: string) => {
    setXrayTransferId(transferId);
    setActiveTab('xray');
  };

  const currentTabMeta = TABS.find((t) => t.key === activeTab) ?? TABS[0];

  return (
    <div className="flex min-h-screen bg-[#F8FAFC] text-slate-900">
      {/* Fixed Left Sidebar (240px) */}
      <aside className="fixed inset-y-0 left-0 z-30 flex w-60 flex-col border-r border-slate-200 bg-white">
        {/* Brand Logo Header */}
        <div className="flex h-16 items-center gap-2.5 border-b border-slate-100 px-5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-[#2563EB] text-white shadow-sm">
            <Landmark className="h-4 w-4" strokeWidth={2} />
          </div>
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold tracking-tight text-slate-900">
              FinFlow Engine
            </div>
            <div className="truncate text-[11px] font-medium text-slate-400">
              Treasury Operations
            </div>
          </div>
        </div>

        {/* Navigation Links */}
        <nav aria-label="Main navigation" className="flex-1 space-y-1 px-3 py-4">
          <div className="px-2.5 pb-1.5 text-[11px] font-semibold uppercase tracking-wider text-slate-400">
            Workspace
          </div>
          {TABS.map((tab) => {
            const Icon = tab.icon;
            const active = activeTab === tab.key;
            return (
              <button
                key={tab.key}
                type="button"
                onClick={() => setActiveTab(tab.key)}
                aria-current={active ? 'page' : undefined}
                className={`flex w-full items-center gap-2.5 rounded-lg px-3 py-2.5 text-left text-sm font-medium transition-colors duration-150 ${
                  active
                    ? 'bg-blue-50 text-[#2563EB]'
                    : 'text-slate-600 hover:bg-slate-50 hover:text-slate-900'
                }`}
              >
                <Icon
                  className={`h-4 w-4 shrink-0 ${active ? 'text-[#2563EB]' : 'text-slate-400'}`}
                  strokeWidth={1.75}
                />
                <span className="truncate">{tab.label}</span>
              </button>
            );
          })}
        </nav>

        {/* Sidebar Footer: 4-Microservice Health Cluster */}
        <div className="border-t border-slate-100 p-3.5">
          <ServiceHealthBar onChaosClick={() => setActiveTab('chaos')} />
        </div>
      </aside>

      {/* Main Content Area (offset by 240px sidebar) */}
      <div className="flex min-w-0 flex-1 flex-col pl-60">
        {/* Spacious Top Header */}
        <header className="sticky top-0 z-20 flex h-16 items-center justify-between gap-4 border-b border-slate-200 bg-white/95 px-8 backdrop-blur-xs">
          <div className="min-w-0">
            <h1 className="truncate text-base font-semibold text-slate-900">
              {currentTabMeta.pageTitle}
            </h1>
            <p className="truncate text-xs text-slate-500">{currentTabMeta.pageSubtitle}</p>
          </div>

          {/* Right: Demo Playbook + Global User Role Selector */}
          <div className="flex shrink-0 items-center gap-2.5">
            <button
              type="button"
              onClick={() => setPlaybookOpen(true)}
              className={`inline-flex h-8 items-center gap-1.5 rounded-lg border px-3 text-xs font-medium transition-colors duration-150 ${
                activeScenario
                  ? 'border-blue-200 bg-blue-50 text-[#2563EB] hover:bg-blue-100/70'
                  : 'border-slate-200 bg-white text-slate-700 hover:bg-slate-50'
              }`}
            >
              <BookOpen className="h-3.5 w-3.5" strokeWidth={1.75} />
              <span>
                {activeScenario ? `Playbook #${activeScenario.number}` : 'Demo Playbook'}
              </span>
            </button>

            <div
              role="group"
              aria-label="Select active role"
              className="inline-flex rounded-lg border border-slate-200 bg-slate-50 p-0.5"
            >
              {ROLE_PRESETS.map((preset) => {
                const selected = activeRole === preset.key;
                return (
                  <button
                    key={preset.key}
                    type="button"
                    onClick={() => handleRoleChange(preset.key)}
                    className={`rounded-md px-3 py-1 text-xs font-medium transition-colors duration-150 ${
                      selected
                        ? 'bg-[#2563EB] text-white shadow-2xs'
                        : 'text-slate-600 hover:text-slate-900'
                    }`}
                  >
                    {preset.label}
                  </button>
                );
              })}
            </div>

            <div className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-2.5 py-1">
              <UserCircle2 className="h-4 w-4 text-slate-400" strokeWidth={1.75} />
              <input
                type="text"
                aria-label="Active user or actor ID"
                value={actorId}
                onChange={(e) => setActorId(e.target.value)}
                className="w-24 bg-transparent font-mono text-xs font-medium text-slate-800 focus:outline-none"
              />
            </div>
          </div>
        </header>

        {/* Page Body */}
        <main className="mx-auto w-full max-w-[1440px] flex-1 px-8 py-6">
          {activeTab === 'transfer' && (
            <TransferStudioTab
              actorId={actorId}
              transferPreset={transferPreset}
              approvalPreset={approvalPreset}
              onTransferCreated={handleTransferCreated}
              onInspectXRay={handleInspectXRay}
            />
          )}
          {activeTab === 'chaos' && (
            <ChaosResilienceTab
              chaosPreset={chaosPreset}
              onInspectXRay={handleInspectXRay}
            />
          )}
          {activeTab === 'xray' && (
            <TransactionXRayTab
              initialTransferId={xrayTransferId}
              sessionTransferIds={sessionTransferIds}
            />
          )}
          {activeTab === 'audit' && <AuditEodTab onInspectXRay={handleInspectXRay} />}
        </main>
      </div>

      <DemoPlaybookDrawer
        open={playbookOpen}
        activeScenarioId={activeScenarioId}
        onClose={() => setPlaybookOpen(false)}
        onSelectScenario={handleSelectScenario}
      />
    </div>
  );
}
