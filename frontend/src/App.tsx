import {
  ArrowLeftRight,
  BookOpen,
  Flame,
  Menu,
  ScanSearch,
  ShieldCheck,
  UserCircle2,
  X,
} from 'lucide-react';
import { useEffect, useState } from 'react';
import { AuditEodTab } from './components/audit/AuditEodTab';
import { ChaosResilienceTab } from './components/chaos/ChaosResilienceTab';
import { DemoPlaybookDrawer } from './components/shared/DemoPlaybookDrawer';
import { ServiceHealthBar } from './components/shared/ServiceHealthBar';
import { Architecture3DStage } from './components/spatial/Architecture3DStage';
import { TransferStudioTab } from './components/transfer/TransferStudioTab';
import { TransactionXRayTab } from './components/xray/TransactionXRayTab';
import {
  DEMO_SCENARIOS,
  type ApprovalFormPreset,
  type ChaosFormPreset,
  type PlaybookScenario,
  type TransferFormPreset,
} from './lib/demoScenarios';

type TabKey = 'transfer' | 'chaos' | 'xray' | 'audit';
type RoleKey = 'USER' | 'MAKER' | 'CHECKER';

interface TabItem {
  key: TabKey;
  label: string;
  shortLabel: string;
  pageTitle: string;
  pageSubtitle: string;
  icon: typeof ArrowLeftRight;
}

const TABS: TabItem[] = [
  {
    key: 'transfer',
    label: 'Internal Transfers',
    shortLabel: 'Transfers',
    pageTitle: 'Internal Transfers & Approvals',
    pageSubtitle:
      'Execute synchronous ACID transfers, test idempotency storms, and enforce >50M Maker-Checker dual control',
    icon: ArrowLeftRight,
  },
  {
    key: 'chaos',
    label: 'Chaos & Resilience',
    shortLabel: 'Chaos',
    pageTitle: 'Chaos & Resilience Control',
    pageSubtitle:
      'Inject downstream Core ESB faults, inspect Circuit Breaker telemetry, and trigger recovery workflows',
    icon: Flame,
  },
  {
    key: 'xray',
    label: 'Transaction X-Ray',
    shortLabel: 'X-Ray',
    pageTitle: 'Transaction X-Ray',
    pageSubtitle:
      'Correlate a single transfer across Payment, Core Ledger, Outbox, Notification, and Audit WORM',
    icon: ScanSearch,
  },
  {
    key: 'audit',
    label: 'Audit & EOD Recon',
    shortLabel: 'Audit',
    pageTitle: 'Audit Trail & EOD Reconciliation',
    pageSubtitle:
      'Verify cryptographic SHA-256 WORM hash chains and resolve daily T+0 settlement discrepancies',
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
  const [packetPulseNonce, setPacketPulseNonce] = useState(0);

  // Guided Demo Playbook & mobile drawer state
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [playbookOpen, setPlaybookOpen] = useState(false);
  const [activeScenarioId, setActiveScenarioId] = useState<string | null>(null);
  const [presetNonce, setPresetNonce] = useState(0);
  const [transferPreset, setTransferPreset] = useState<TransferFormPreset | null>(null);
  const [approvalPreset, setApprovalPreset] = useState<ApprovalFormPreset | null>(null);
  const [chaosPreset, setChaosPreset] = useState<ChaosFormPreset | null>(null);

  useEffect(() => {
    if (!mobileNavOpen) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setMobileNavOpen(false);
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [mobileNavOpen]);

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

  const handleTransferCreated = (transferId?: string) => {
    setPacketPulseNonce((n) => n + 1);
    if (transferId) {
      setSessionTransferIds((prev) =>
        prev.includes(transferId) ? prev : [transferId, ...prev].slice(0, 20),
      );
    }
  };

  const handleInspectXRay = (transferId: string) => {
    setXrayTransferId(transferId);
    setActiveTab('xray');
  };

  const selectTab = (tab: TabKey) => {
    setActiveTab(tab);
    setMobileNavOpen(false);
  };

  const currentTabMeta = TABS.find((t) => t.key === activeTab) ?? TABS[0];

  const renderSidebarContent = (showCloseButton: boolean) => (
    <>
      {/* Brand Logo Header with 3D Emblem */}
      <div className="flex h-16 items-center justify-between gap-3 border-b border-zinc-800/80 px-4">
        <div className="flex min-w-0 items-center gap-3">
          <img
            src="/finflow-icon.png"
            alt="FinFlow Engine"
            className="h-9 w-9 shrink-0 rounded-lg border border-zinc-700/70 object-cover"
          />
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold tracking-tight text-zinc-100">
              FinFlow Engine
            </div>
            <div className="truncate font-mono text-[10px] tracking-wide text-emerald-400">
              TWO-PLANE CORE
            </div>
          </div>
        </div>
        {showCloseButton && (
          <button
            type="button"
            onClick={() => setMobileNavOpen(false)}
            aria-label="Close navigation menu"
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-zinc-400 transition-colors duration-150 hover:border-zinc-700 hover:text-zinc-100"
          >
            <X className="h-4 w-4" strokeWidth={1.75} />
          </button>
        )}
      </div>

      {/* Navigation Links */}
      <nav aria-label="Main navigation" className="flex-1 space-y-1 overflow-y-auto px-3 py-4">
        <div className="px-2.5 pb-1.5 font-mono text-[10px] font-medium uppercase tracking-wider text-zinc-500">
          Operations
        </div>
        {TABS.map((tab) => {
          const Icon = tab.icon;
          const active = activeTab === tab.key;
          return (
            <button
              key={tab.key}
              type="button"
              onClick={() => selectTab(tab.key)}
              aria-current={active ? 'page' : undefined}
              className={`flex w-full items-center gap-2.5 rounded-lg border px-3 py-2 text-left text-xs font-medium transition-colors duration-150 ${
                active
                  ? 'border-emerald-500/30 bg-emerald-500/12 text-emerald-300'
                  : 'border-transparent text-zinc-400 hover:bg-zinc-900 hover:text-zinc-100'
              }`}
            >
              <Icon
                className={`h-4 w-4 shrink-0 ${active ? 'text-emerald-400' : 'text-zinc-500'}`}
                strokeWidth={1.75}
              />
              <span className="truncate">{tab.label}</span>
            </button>
          );
        })}
      </nav>

      {/* Sidebar Footer: 4-Microservice Health Cluster */}
      <div className="border-t border-zinc-800/80 p-3.5">
        <ServiceHealthBar onChaosClick={() => selectTab('chaos')} />
      </div>
    </>
  );

  return (
    <div className="finflow-grid-bg flex min-h-screen overflow-x-clip bg-[#09090b] text-zinc-100">
      {/* Desktop Fixed Left Sidebar (244px) */}
      <aside className="fixed inset-y-0 left-0 z-30 hidden w-[244px] flex-col border-r border-zinc-800/90 bg-[#0d0d11] lg:flex">
        {renderSidebarContent(false)}
      </aside>

      {/* Mobile / Tablet Slide-Over Navigation Drawer */}
      {mobileNavOpen && (
        <div className="fixed inset-0 z-50 flex lg:hidden">
          <button
            type="button"
            aria-label="Close navigation menu"
            onClick={() => setMobileNavOpen(false)}
            className="fixed inset-0 bg-black/65 backdrop-blur-xs transition-opacity duration-150"
          />
          <aside
            role="dialog"
            aria-modal="true"
            aria-label="Navigation menu"
            className="relative z-10 flex h-full w-[272px] max-w-[85vw] flex-col border-r border-zinc-800 bg-[#0d0d11]"
          >
            {renderSidebarContent(true)}
          </aside>
        </div>
      )}

      {/* Main Content Area */}
      <div className="flex min-w-0 flex-1 flex-col lg:pl-[244px]">
        {/* Top Header */}
        <header className="sticky top-0 z-20 flex flex-col gap-2.5 border-b border-zinc-800/80 bg-[#09090b]/95 px-4 py-2.5 backdrop-blur-md sm:px-6 lg:h-16 lg:flex-row lg:items-center lg:justify-between lg:gap-4 lg:px-7 lg:py-0">
          <div className="flex min-w-0 items-center justify-between gap-2.5">
            <div className="flex min-w-0 items-center gap-2.5">
              <button
                type="button"
                onClick={() => setMobileNavOpen(true)}
                aria-label="Open navigation menu"
                className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-zinc-300 transition-colors duration-150 hover:border-zinc-700 hover:text-zinc-100 lg:hidden"
              >
                <Menu className="h-4 w-4" strokeWidth={1.75} />
              </button>
              <div className="min-w-0">
                <h1 className="truncate text-sm font-semibold tracking-tight text-zinc-100 sm:text-base">
                  {currentTabMeta.pageTitle}
                </h1>
                <p className="hidden truncate text-xs text-zinc-400 sm:block">
                  {currentTabMeta.pageSubtitle}
                </p>
              </div>
            </div>

            {/* Compact Playbook trigger visible on mobile top row */}
            <button
              type="button"
              onClick={() => setPlaybookOpen(true)}
              aria-label={activeScenario ? `Open Playbook #${activeScenario.number}` : 'Open Demo Playbook'}
              className={`inline-flex h-8 shrink-0 items-center gap-1.5 rounded-lg border px-2.5 text-xs font-medium transition-colors duration-150 lg:hidden ${
                activeScenario
                  ? 'border-emerald-500/40 bg-emerald-500/12 text-emerald-300 hover:bg-emerald-500/20'
                  : 'border-zinc-800 bg-zinc-900 text-zinc-200 hover:border-zinc-700 hover:bg-zinc-800'
              }`}
            >
              <BookOpen className="h-3.5 w-3.5" strokeWidth={1.75} />
              <span>
                {activeScenario ? `#${activeScenario.number}` : 'Playbook'}
              </span>
            </button>
          </div>

          {/* Right: Demo Playbook (desktop) + Global User Role Selector */}
          <div className="flex flex-wrap items-center justify-between gap-2 lg:shrink-0 lg:flex-nowrap lg:justify-end lg:gap-2.5">
            <button
              type="button"
              onClick={() => setPlaybookOpen(true)}
              className={`hidden h-8 items-center gap-1.5 rounded-lg border px-3 text-xs font-medium transition-colors duration-150 lg:inline-flex ${
                activeScenario
                  ? 'border-emerald-500/40 bg-emerald-500/12 text-emerald-300 hover:bg-emerald-500/20'
                  : 'border-zinc-800 bg-zinc-900 text-zinc-200 hover:border-zinc-700 hover:bg-zinc-800'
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
              className="inline-flex rounded-lg border border-zinc-800 bg-zinc-950 p-0.5"
            >
              {ROLE_PRESETS.map((preset) => {
                const selected = activeRole === preset.key;
                return (
                  <button
                    key={preset.key}
                    type="button"
                    onClick={() => handleRoleChange(preset.key)}
                    className={`rounded-md px-2 py-1 text-xs font-medium transition-colors duration-150 sm:px-2.5 ${
                      selected
                        ? 'bg-emerald-500 font-semibold text-zinc-950'
                        : 'text-zinc-400 hover:text-zinc-100'
                    }`}
                  >
                    {preset.label}
                  </button>
                );
              })}
            </div>

            <div className="inline-flex min-w-0 items-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-900 px-2.5 py-1">
              <UserCircle2 className="h-4 w-4 shrink-0 text-zinc-400" strokeWidth={1.75} />
              <input
                type="text"
                aria-label="Active user or actor ID"
                value={actorId}
                onChange={(e) => setActorId(e.target.value)}
                className="w-20 bg-transparent font-mono text-xs font-medium text-zinc-100 focus:outline-none sm:w-24"
              />
            </div>
          </div>
        </header>

        {/* Page Body */}
        <main className="mx-auto w-full max-w-[1440px] flex-1 space-y-4 px-4 pt-4 pb-20 sm:space-y-6 sm:px-6 sm:pt-6 lg:px-7 lg:pb-6">
          {/* Interactive 3D Live Two-Plane Topology Stage on Transfers & Chaos screens */}
          {(activeTab === 'transfer' || activeTab === 'chaos') && (
            <Architecture3DStage
              pulseNonce={packetPulseNonce}
              onOpenChaos={() => setActiveTab('chaos')}
            />
          )}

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

      {/* Mobile / Tablet Bottom Navigation Bar */}
      <nav
        aria-label="Mobile navigation"
        className="fixed inset-x-0 bottom-0 z-30 grid grid-cols-4 border-t border-zinc-800/90 bg-[#0d0d11]/95 backdrop-blur-md lg:hidden"
      >
        {TABS.map((tab) => {
          const Icon = tab.icon;
          const active = activeTab === tab.key;
          return (
            <button
              key={tab.key}
              type="button"
              onClick={() => selectTab(tab.key)}
              aria-current={active ? 'page' : undefined}
              className={`flex flex-col items-center justify-center gap-1 py-2 text-[11px] font-medium transition-colors duration-150 ${
                active ? 'text-emerald-400' : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <Icon className="h-4 w-4 shrink-0" strokeWidth={1.75} />
              <span className="truncate">{tab.shortLabel}</span>
            </button>
          );
        })}
      </nav>

      <DemoPlaybookDrawer
        open={playbookOpen}
        activeScenarioId={activeScenarioId}
        onClose={() => setPlaybookOpen(false)}
        onSelectScenario={handleSelectScenario}
      />
    </div>
  );
}
