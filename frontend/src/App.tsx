import {
  Activity,
  ArrowLeftRight,
  ArrowRight,
  BookOpen,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Command,
  Database,
  Flame,
  Layers,
  Lock,
  Plus,
  ScanSearch,
  Shield,
  ShieldAlert,
  ShieldCheck,
  UserCircle2,
} from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { AuditEodTab } from './components/audit/AuditEodTab';
import { ChaosResilienceTab } from './components/chaos/ChaosResilienceTab';
import {
  RailwayRailStation,
  RailwayRailTrack,
  ScrollProgressHairline,
} from './components/motion/RailwayScrollRail';
import { ScrollReveal } from './components/motion/ScrollReveal';
import { SpotlightCard } from './components/motion/SpotlightCard';
import { CommandPaletteModal } from './components/shared/CommandPaletteModal';
import { DemoPlaybookDrawer } from './components/shared/DemoPlaybookDrawer';
import { ServiceHealthBar } from './components/shared/ServiceHealthBar';
import {
  RailwayTopologyCanvas,
  type ClusterHealthMap,
} from './components/spatial/RailwayTopologyCanvas';
import { TransferStudioTab } from './components/transfer/TransferStudioTab';
import { TransactionXRayTab } from './components/xray/TransactionXRayTab';
import { resolveApiUrl } from './lib/api/baseUrl';
import { getChaosConfig } from './lib/api/coreApi';
import {
  DEMO_SCENARIOS,
  type ApprovalFormPreset,
  type ChaosFormPreset,
  type PlaybookScenario,
  type TransferFormPreset,
} from './lib/demoScenarios';
import type { ChaosConfigResponse } from './types/api';

type TabKey = 'architecture' | 'transfer' | 'chaos' | 'xray' | 'audit';
type RoleKey = 'USER' | 'MAKER' | 'CHECKER';

interface TabItem {
  key: TabKey;
  label: string;
  shortLabel: string;
  pageTitle: string;
  pageSubtitle: string;
  icon: typeof Layers;
}

const TABS: TabItem[] = [
  {
    key: 'architecture',
    label: 'Architecture',
    shortLabel: 'Canvas',
    pageTitle: 'Two-Plane Architecture Canvas',
    pageSubtitle: 'Live synchronous money plane & asynchronous Kafka/WORM topology',
    icon: Layers,
  },
  {
    key: 'transfer',
    label: 'Transfers',
    shortLabel: 'Transfers',
    pageTitle: 'Internal Transfers & Approvals',
    pageSubtitle:
      'Execute synchronous ACID transfers, test idempotency storms, and enforce >50M Maker-Checker dual control',
    icon: ArrowLeftRight,
  },
  {
    key: 'chaos',
    label: 'Chaos',
    shortLabel: 'Chaos',
    pageTitle: 'Chaos & Resilience Control',
    pageSubtitle:
      'Inject downstream Core ESB faults, inspect Circuit Breaker telemetry, and trigger recovery workflows',
    icon: Flame,
  },
  {
    key: 'xray',
    label: 'X-Ray',
    shortLabel: 'X-Ray',
    pageTitle: 'Transaction X-Ray',
    pageSubtitle:
      'Correlate a single transfer across Payment, Core Ledger, Outbox, Notification, and Audit WORM',
    icon: ScanSearch,
  },
  {
    key: 'audit',
    label: 'Audit & EOD',
    shortLabel: 'Audit',
    pageTitle: 'Audit Trail & EOD Reconciliation',
    pageSubtitle:
      'Verify cryptographic SHA-256 WORM hash chains and resolve daily T+0 settlement discrepancies',
    icon: ShieldCheck,
  },
];

const ROLE_PRESETS: Array<{ key: RoleKey; label: string; envName: string; defaultId: string }> = [
  { key: 'USER', label: 'User', envName: 'retail-user', defaultId: 'user-001' },
  { key: 'MAKER', label: 'Maker', envName: 'maker-ops', defaultId: 'maker-01' },
  { key: 'CHECKER', label: 'Checker', envName: 'checker-ops', defaultId: 'checker-01' },
];

const HEALTH_SERVICES: Array<{
  key: keyof ClusterHealthMap;
  healthPath: string;
}> = [
  { key: 'payment', healthPath: '/ops/payment/actuator/health' },
  { key: 'core', healthPath: '/ops/core/actuator/health' },
  { key: 'notification', healthPath: '/ops/notification/actuator/health' },
  { key: 'audit', healthPath: '/ops/audit/actuator/health' },
];

export default function App() {
  const [activeTab, setActiveTab] = useState<TabKey>('architecture');
  const [activeRole, setActiveRole] = useState<RoleKey>('USER');
  const [actorId, setActorId] = useState('user-001');
  const [xrayTransferId, setXrayTransferId] = useState('');
  const [sessionTransferIds, setSessionTransferIds] = useState<string[]>([]);
  const [packetPulseNonce, setPacketPulseNonce] = useState(0);

  // Railway top cluster telemetry & Activity popover
  const [clusterHealth, setClusterHealth] = useState<ClusterHealthMap>({
    payment: 'CHECKING',
    core: 'CHECKING',
    notification: 'CHECKING',
    audit: 'CHECKING',
  });
  const [chaosConfig, setChaosConfig] = useState<ChaosConfigResponse | null>(null);
  const [activityOpen, setActivityOpen] = useState(false);
  const [commandOpen, setCommandOpen] = useState(false);

  // Guided Demo Playbook state
  const [playbookOpen, setPlaybookOpen] = useState(false);
  const [activeScenarioId, setActiveScenarioId] = useState<string | null>(null);
  const [presetNonce, setPresetNonce] = useState(0);
  const [transferPreset, setTransferPreset] = useState<TransferFormPreset | null>(null);
  const [approvalPreset, setApprovalPreset] = useState<ApprovalFormPreset | null>(null);
  const [chaosPreset, setChaosPreset] = useState<ChaosFormPreset | null>(null);

  const pollCluster = useCallback(async () => {
    const checks = HEALTH_SERVICES.map(async (svc) => {
      try {
        const res = await fetch(resolveApiUrl(svc.healthPath), { method: 'GET' });
        if (!res.ok) return [svc.key, 'DOWN'] as const;
        const body = (await res.json()) as { status?: string };
        return [svc.key, body.status === 'UP' ? 'UP' : 'DOWN'] as const;
      } catch {
        return [svc.key, 'DOWN'] as const;
      }
    });

    const [results, chaosRes] = await Promise.all([Promise.all(checks), getChaosConfig()]);
    const next: ClusterHealthMap = {
      payment: 'DOWN',
      core: 'DOWN',
      notification: 'DOWN',
      audit: 'DOWN',
    };
    for (const [k, v] of results) {
      next[k] = v;
    }
    setClusterHealth(next);
    if (chaosRes.ok && chaosRes.data) {
      setChaosConfig(chaosRes.data);
    }
  }, []);

  useEffect(() => {
    void pollCluster();
    const id = window.setInterval(() => {
      void pollCluster();
    }, 5000);
    return () => window.clearInterval(id);
  }, [pollCluster]);

  // Global Cmd+K / Ctrl+K shortcut for Railway Command Palette
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        setCommandOpen((prev) => !prev);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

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

  const upCount = Object.values(clusterHealth).filter((s) => s === 'UP').length;
  const isChaosActive = chaosConfig !== null && chaosConfig.mode !== 'NORMAL';
  const currentTabMeta = TABS.find((t) => t.key === activeTab) ?? TABS[0];

  return (
    <div className="railway-dot-canvas flex min-h-screen flex-col overflow-x-clip bg-[#110f1a] text-zinc-100">
      {/* Railway Top Announcement / Cluster Status Strip */}
      <div
        className={`border-b px-4 py-1.5 text-center text-[11px] sm:px-6 ${
          isChaosActive
            ? 'border-amber-500/30 bg-amber-950/35 text-amber-200'
            : 'border-violet-500/20 bg-[#1a1429] text-violet-200/90'
        }`}
      >
        <div className="mx-auto flex max-w-[1440px] flex-wrap items-center justify-center gap-x-3 gap-y-1">
          {isChaosActive && chaosConfig ? (
            <>
              <span className="inline-flex items-center gap-1.5 font-medium">
                <span className="h-1.5 w-1.5 rounded-full bg-amber-400" />
                <span>
                  Chaos fault injected on Core ESB: <strong className="font-mono">{chaosConfig.mode}</strong>
                  {chaosConfig.delayMs > 0 ? ` (+${chaosConfig.delayMs} ms)` : ''}
                </span>
              </span>
              <button
                type="button"
                onClick={() => setActiveTab('chaos')}
                className="inline-flex items-center gap-1 font-medium text-amber-300 underline-offset-2 hover:underline"
              >
                <span>Open Chaos Control</span>
                <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
              </button>
            </>
          ) : (
            <>
              <span className="inline-flex items-center gap-1.5">
                <span
                  className={`h-1.5 w-1.5 rounded-full ${
                    upCount === 4 ? 'bg-emerald-400' : upCount > 0 ? 'bg-amber-400' : 'bg-zinc-500'
                  }`}
                />
                <span>
                  FinFlow Cluster: <span className="font-mono tabular-nums">{upCount}/4</span> services online · Two-Plane ACID + Outbox + WORM
                </span>
              </span>
              <button
                type="button"
                onClick={() => setPlaybookOpen(true)}
                className="inline-flex items-center gap-1 font-medium text-violet-300 underline-offset-2 hover:text-violet-200 hover:underline"
              >
                <span>
                  {activeScenario ? `Active: Playbook #${activeScenario.number}` : 'Guided Demo Playbook'}
                </span>
                <ArrowRight className="h-3 w-3" strokeWidth={1.75} />
              </button>
            </>
          )}
        </div>
      </div>

      {/* Railway Workspace Top Header */}
      <header className="sticky top-0 z-30 border-b border-[#262335] bg-[#13111c]/95 backdrop-blur-md">
        <ScrollProgressHairline />
        <div className="mx-auto flex max-w-[1440px] flex-col gap-2.5 px-4 py-2.5 sm:px-6 lg:h-14 lg:flex-row lg:items-center lg:justify-between lg:gap-4 lg:py-0">
          {/* Left: Railway Project / Environment Breadcrumb */}
          <div className="flex min-w-0 items-center justify-between gap-3">
            <div className="flex min-w-0 items-center gap-2.5">
              <button
                type="button"
                onClick={() => setActiveTab('architecture')}
                className="flex items-center gap-2 rounded-md focus:outline-none"
              >
                <img
                  src="/finflow-icon.png"
                  alt="FinFlow Engine"
                  className="h-7 w-7 shrink-0 rounded-full border border-[#2f2b42] object-cover"
                />
                <span className="truncate text-sm font-semibold tracking-tight text-zinc-100">
                  finflow-engine
                </span>
              </button>

              <span className="text-zinc-600">/</span>

              {/* Role Switcher integrated like Railway's Environment Selector */}
              <div
                role="group"
                aria-label="Select active role"
                className="inline-flex items-center rounded-md border border-[#2b283b] bg-[#181622] p-0.5"
              >
                {ROLE_PRESETS.map((preset) => {
                  const selected = activeRole === preset.key;
                  return (
                    <button
                      key={preset.key}
                      type="button"
                      onClick={() => handleRoleChange(preset.key)}
                      className={`rounded px-2 py-0.5 text-[11px] font-medium transition-colors duration-150 ${
                        selected
                          ? 'bg-[#7c3aed] text-white'
                          : 'text-zinc-400 hover:text-zinc-100'
                      }`}
                    >
                      {preset.label}
                    </button>
                  );
                })}
              </div>

              <div className="hidden items-center gap-1 rounded-md border border-[#2b283b] bg-[#181622] px-2 py-0.5 sm:inline-flex">
                <UserCircle2 className="h-3.5 w-3.5 shrink-0 text-zinc-400" strokeWidth={1.75} />
                <input
                  type="text"
                  aria-label="Active user or actor ID"
                  value={actorId}
                  onChange={(e) => setActorId(e.target.value)}
                  className="w-20 bg-transparent font-mono text-[11px] font-medium text-zinc-200 focus:outline-none"
                />
              </div>
            </div>

            {/* Mobile quick actions */}
            <div className="flex items-center gap-1.5 lg:hidden">
              <button
                type="button"
                onClick={() => setCommandOpen(true)}
                aria-label="Open command palette"
                className="inline-flex h-8 items-center gap-1 rounded-md border border-[#2b283b] bg-[#181622] px-2.5 text-xs font-medium text-zinc-200"
              >
                <Plus className="h-3.5 w-3.5 text-violet-400" strokeWidth={1.75} />
                <span className="hidden sm:inline">Create</span>
              </button>
              <button
                type="button"
                onClick={() => setPlaybookOpen(true)}
                className="inline-flex h-8 items-center gap-1 rounded-md bg-[#7c3aed] px-2.5 text-xs font-medium text-white hover:bg-[#6d28d9]"
              >
                <BookOpen className="h-3.5 w-3.5" strokeWidth={1.75} />
                <span>{activeScenario ? `#${activeScenario.number}` : 'Playbook'}</span>
              </button>
            </div>
          </div>

          {/* Mobile Actor ID input row */}
          <div className="flex items-center justify-between gap-2 sm:hidden">
            <span className="truncate text-xs text-zinc-400">{currentTabMeta.pageTitle}</span>
            <div className="inline-flex shrink-0 items-center gap-1 rounded-md border border-[#2b283b] bg-[#181622] px-2 py-0.5">
              <UserCircle2 className="h-3.5 w-3.5 text-zinc-400" strokeWidth={1.75} />
              <input
                type="text"
                aria-label="Active user or actor ID on mobile"
                value={actorId}
                onChange={(e) => setActorId(e.target.value)}
                className="w-20 bg-transparent font-mono text-[11px] font-medium text-zinc-200 focus:outline-none"
              />
            </div>
          </div>

          {/* Desktop Right: Railway Underline Tabs + Command Palette + Playbook */}
          <div className="hidden items-center gap-5 lg:flex">
            <nav aria-label="Workspace navigation" className="flex h-14 items-center gap-1">
              {TABS.map((tab) => {
                const active = activeTab === tab.key;
                return (
                  <button
                    key={tab.key}
                    type="button"
                    onClick={() => setActiveTab(tab.key)}
                    aria-current={active ? 'page' : undefined}
                    className={`relative flex h-14 items-center px-3 text-xs font-medium transition-colors duration-150 ${
                      active ? 'text-zinc-100' : 'text-zinc-400 hover:text-zinc-200'
                    }`}
                  >
                    <span>{tab.label}</span>
                    {active && (
                      <span className="absolute inset-x-2 bottom-0 h-0.5 rounded-full bg-[#8b5cf6]" />
                    )}
                  </button>
                );
              })}
            </nav>

            <div className="h-4 w-px bg-[#2b283b]" />

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => setCommandOpen(true)}
                className="inline-flex h-8 items-center gap-1.5 rounded-md border border-[#2b283b] bg-[#181622] px-2.5 text-xs font-medium text-zinc-200 transition-colors duration-150 hover:border-[#3d3854] hover:bg-[#1f1c2d]"
              >
                <Command className="h-3 w-3 text-zinc-400" strokeWidth={1.75} />
                <span>K</span>
              </button>

              <button
                type="button"
                onClick={() => setPlaybookOpen(true)}
                className="inline-flex h-8 items-center gap-1.5 rounded-md bg-[#7c3aed] px-3 text-xs font-medium text-white transition-colors duration-150 hover:bg-[#6d28d9]"
              >
                <BookOpen className="h-3.5 w-3.5" strokeWidth={1.75} />
                <span>
                  {activeScenario ? `Playbook #${activeScenario.number}` : 'Demo Playbook'}
                </span>
              </button>
            </div>
          </div>
        </div>
      </header>

      {/* Main Content Container */}
      <main className="mx-auto w-full max-w-[1440px] flex-1 space-y-6 px-4 pt-5 pb-24 sm:px-6 sm:pt-7 lg:px-8">
        {/* Railway Editorial Hero + Vertical Scroll Spine when on Architecture Tab */}
        {activeTab === 'architecture' && (
          <div key="tab-architecture" className="railway-tab-enter space-y-10 sm:space-y-14">
            <ScrollReveal offsetY={10}>
              <div className="flex flex-col items-center justify-between gap-5 pt-2 text-center md:pt-4">
                <div className="max-w-2xl space-y-3">
                  <h1 className="font-editorial text-3xl font-medium tracking-tight text-zinc-100 sm:text-5xl">
                    Two-plane banking, shipped with zero duplicate debit
                  </h1>
                  <p className="text-sm text-zinc-400 sm:text-base">
                    Execute synchronous ACID transfers, inject Core ESB faults, inspect cross-service traces, and verify immutable SHA-256 audit chains on one canvas.
                  </p>
                </div>

                <div className="flex flex-wrap items-center justify-center gap-3">
                  <button
                    type="button"
                    onClick={() => setActiveTab('transfer')}
                    className="inline-flex h-10 items-center gap-2 rounded-md bg-[#7c3aed] px-5 text-sm font-medium text-white transition-colors duration-150 hover:bg-[#6d28d9] active:scale-[0.99]"
                  >
                    <span>Execute Transfer</span>
                    <ArrowRight className="h-4 w-4" strokeWidth={1.75} />
                  </button>
                  <button
                    type="button"
                    onClick={() => setCommandOpen(true)}
                    className="inline-flex h-10 items-center gap-2 rounded-md border border-[#2b283b] bg-[#181622] px-5 text-sm font-medium text-zinc-200 transition-colors duration-150 hover:border-[#3d3854] hover:bg-[#1f1c2d] active:scale-[0.99]"
                  >
                    <span>Quick Actions (⌘K)</span>
                  </button>
                </div>
              </div>
            </ScrollReveal>

            <RailwayRailTrack>
              {/* Station 1: Build & Execute Topology Canvas */}
              <RailwayRailStation badge="Build and execute" tone="violet">
                <ScrollReveal delayMs={60}>
                  <RailwayTopologyCanvas
                    pulseNonce={packetPulseNonce}
                    health={clusterHealth}
                    onSync={() => void pollCluster()}
                    onOpenCreate={() => setCommandOpen(true)}
                    onNavigateTab={(t) => setActiveTab(t)}
                  />
                </ScrollReveal>
              </RailwayRailStation>

              {/* Station 2: Network & Protect (Railway Screenshot 4 inspired live link view) */}
              <RailwayRailStation badge="Network and protect" tone="emerald">
                <div className="grid grid-cols-1 items-center gap-8 lg:grid-cols-12">
                  <ScrollReveal className="space-y-5 lg:col-span-6">
                    <div className="space-y-2.5">
                      <h2 className="font-editorial text-2xl font-medium tracking-tight text-zinc-100 sm:text-4xl">
                        Instant settlement.
                        <br />
                        Zero duplicate debit.
                      </h2>
                      <p className="text-sm leading-relaxed text-zinc-400">
                        Synchronous money movement runs outside database locks with conditional ledger debits, idempotency replay protection, and fail-fast Circuit Breakers.
                      </p>
                      <button
                        type="button"
                        onClick={() => setActiveTab('chaos')}
                        className="inline-flex items-center gap-1.5 pt-1 text-xs font-medium text-emerald-400 hover:text-emerald-300"
                      >
                        <span>Open Chaos &amp; Resilience</span>
                        <ArrowRight className="h-3.5 w-3.5" strokeWidth={1.75} />
                      </button>
                    </div>

                    <div className="divide-y divide-[#262335] border-t border-[#262335]">
                      <div className="flex items-start gap-3 py-3.5">
                        <Lock className="mt-0.5 h-4 w-4 shrink-0 text-emerald-400" strokeWidth={1.75} />
                        <div>
                          <div className="text-xs font-semibold text-zinc-100">
                            Split TX1 / HTTP / TX2 boundaries
                          </div>
                          <p className="mt-0.5 text-xs text-zinc-400">
                            Outbound Core ESB calls never hold HikariCP database transactions open under high latency.
                          </p>
                        </div>
                      </div>
                      <div className="flex items-start gap-3 py-3.5">
                        <Shield className="mt-0.5 h-4 w-4 shrink-0 text-emerald-400" strokeWidth={1.75} />
                        <div>
                          <div className="text-xs font-semibold text-zinc-100">
                            Idempotency enforced at every hop
                          </div>
                          <p className="mt-0.5 text-xs text-zinc-400">
                            Client UUID v4 key, <span className="font-mono text-zinc-300">X-External-Ref</span> unique ledger index, and Kafka eventId deduplication.
                          </p>
                        </div>
                      </div>
                      <div className="flex items-start gap-3 py-3.5">
                        <Flame className="mt-0.5 h-4 w-4 shrink-0 text-emerald-400" strokeWidth={1.75} />
                        <div>
                          <div className="text-xs font-semibold text-zinc-100">
                            Timeout never means failed
                          </div>
                          <p className="mt-0.5 text-xs text-zinc-400">
                            Unknown timeouts move to <span className="font-mono text-amber-300">PENDING_VERIFY</span> for <span className="font-mono text-zinc-300">SKIP LOCKED</span> reconciliation.
                          </p>
                        </div>
                      </div>
                    </div>
                  </ScrollReveal>

                  <ScrollReveal delayMs={120} className="lg:col-span-6">
                    <SpotlightCard
                      spotColor="rgba(16, 185, 129, 0.12)"
                      className="rounded-xl border border-[#2b283b] bg-[#151320] p-5 sm:p-7"
                    >
                      <div className="mx-auto flex max-w-md flex-col items-stretch">
                        {/* Upper Service Card */}
                        <div className="rounded-lg border border-[#2f2b42] bg-[#181622] p-4">
                          <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2.5">
                              <div className="flex h-7 w-7 items-center justify-center rounded-full border border-violet-500/35 bg-violet-500/15 text-violet-300">
                                <ArrowLeftRight className="h-3.5 w-3.5" strokeWidth={1.75} />
                              </div>
                              <div>
                                <div className="text-sm font-semibold text-zinc-100">
                                  payment-service
                                </div>
                                <div className="font-mono text-[11px] text-zinc-400">
                                  payment-api.finflow.internal
                                </div>
                              </div>
                            </div>
                            <span className="font-mono text-[11px] text-zinc-500">:8081</span>
                          </div>
                          <div className="mt-3 flex items-center gap-1.5 text-xs text-emerald-400">
                            <CheckCircle2 className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
                            <span>
                              {clusterHealth.payment === 'UP'
                                ? 'Online · TX1/TX2 Ready'
                                : 'Checking health'}
                            </span>
                          </div>
                        </div>

                        {/* Vertical Animated Dotted Stream + Live Protocol Pill */}
                        <div className="relative flex flex-col items-center py-5">
                          <div
                            aria-hidden="true"
                            className={`pointer-events-none absolute inset-y-0 left-1/2 w-px -translate-x-1/2 overflow-hidden ${
                              isChaosActive && chaosConfig?.mode === 'CORE_DOWN'
                                ? 'bg-red-500/35'
                                : isChaosActive
                                  ? 'bg-amber-500/30'
                                  : 'bg-emerald-500/35'
                            }`}
                          >
                            {!(isChaosActive && chaosConfig?.mode === 'CORE_DOWN') && (
                              <span
                                style={{
                                  animationDuration: isChaosActive ? '3s' : '1.6s',
                                }}
                                className={`railway-stream-dot-y block h-2.5 w-1 -translate-x-[1.5px] rounded-full ${
                                  isChaosActive ? 'bg-amber-400' : 'bg-emerald-400'
                                }`}
                              />
                            )}
                          </div>

                          <button
                            type="button"
                            onClick={() => setActiveTab('chaos')}
                            className={`relative z-10 inline-flex flex-wrap items-center justify-center gap-2 rounded-full border px-3.5 py-1.5 font-mono text-[11px] font-medium transition-colors duration-150 ${
                              isChaosActive && chaosConfig?.mode === 'CORE_DOWN'
                                ? 'border-red-500/45 bg-[#23141b] text-red-300'
                                : isChaosActive
                                  ? 'border-amber-500/45 bg-[#221b14] text-amber-300'
                                  : 'border-emerald-500/45 bg-[#12221c] text-emerald-300'
                            }`}
                          >
                            {isChaosActive && chaosConfig?.mode === 'CORE_DOWN' ? (
                              <ShieldAlert className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
                            ) : (
                              <CheckCircle2 className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
                            )}
                            <span>TCP:8082</span>
                            <span className="opacity-40">|</span>
                            <span>ACID</span>
                            <span className="opacity-40">|</span>
                            <span className="tabular-nums">
                              {isChaosActive && chaosConfig
                                ? `${chaosConfig.mode}${chaosConfig.delayMs > 0 ? ` +${chaosConfig.delayMs}ms` : ''}`
                                : 'traceparent'}
                            </span>
                          </button>
                        </div>

                        {/* Lower Core Ledger Card */}
                        <div className="rounded-lg border border-[#2f2b42] bg-[#181622] p-4">
                          <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2.5">
                              <div className="flex h-7 w-7 items-center justify-center rounded-md border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
                                <Database className="h-3.5 w-3.5" strokeWidth={1.75} />
                              </div>
                              <div>
                                <div className="text-sm font-semibold text-zinc-100">
                                  mock-core-esb
                                </div>
                                <div className="font-mono text-[11px] text-zinc-400">
                                  core-ledger.finflow.internal
                                </div>
                              </div>
                            </div>
                            <span className="font-mono text-[11px] text-zinc-500">:8082</span>
                          </div>
                          <div
                            className={`mt-3 flex items-center gap-1.5 text-xs ${
                              isChaosActive && chaosConfig?.mode === 'CORE_DOWN'
                                ? 'text-red-400'
                                : isChaosActive
                                  ? 'text-amber-400'
                                  : 'text-emerald-400'
                            }`}
                          >
                            <CheckCircle2 className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
                            <span>
                              {isChaosActive && chaosConfig
                                ? `Fault injected: ${chaosConfig.mode}`
                                : clusterHealth.core === 'UP'
                                  ? 'Online · Ascending account lock'
                                  : 'Checking health'}
                            </span>
                          </div>
                        </div>
                      </div>
                    </SpotlightCard>
                  </ScrollReveal>
                </div>
              </RailwayRailStation>

              {/* Station 3: Observe & Verify Cluster Mesh + Quick Jump */}
              <RailwayRailStation badge="Observe and verify" tone="violet">
                <div className="space-y-4">
                  <ScrollReveal>
                    <SpotlightCard className="rounded-xl border border-[#2b283b] bg-[#181622]/95 p-4 sm:p-5">
                      <ServiceHealthBar onChaosClick={() => setActiveTab('chaos')} />
                    </SpotlightCard>
                  </ScrollReveal>

                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                    <ScrollReveal delayMs={40}>
                      <SpotlightCard className="h-full rounded-xl border border-[#2b283b] bg-[#181622] transition-colors duration-150 hover:border-violet-500/45">
                        <button
                          type="button"
                          onClick={() => setActiveTab('xray')}
                          className="flex h-full w-full flex-col justify-between p-4 text-left"
                        >
                          <div className="flex items-center justify-between">
                            <ScanSearch className="h-4 w-4 text-violet-300" strokeWidth={1.75} />
                            <ArrowRight className="h-3.5 w-3.5 text-zinc-500" strokeWidth={1.75} />
                          </div>
                          <div className="mt-3">
                            <div className="text-sm font-semibold text-zinc-100">
                              Transaction X-Ray
                            </div>
                            <p className="mt-1 text-xs text-zinc-400">
                              Trace one ULID across TX1, Core ESB, Outbox, Notification, and WORM.
                            </p>
                          </div>
                        </button>
                      </SpotlightCard>
                    </ScrollReveal>

                    <ScrollReveal delayMs={100}>
                      <SpotlightCard className="h-full rounded-xl border border-[#2b283b] bg-[#181622] transition-colors duration-150 hover:border-violet-500/45">
                        <button
                          type="button"
                          onClick={() => setActiveTab('audit')}
                          className="flex h-full w-full flex-col justify-between p-4 text-left"
                        >
                          <div className="flex items-center justify-between">
                            <ShieldCheck className="h-4 w-4 text-emerald-400" strokeWidth={1.75} />
                            <ArrowRight className="h-3.5 w-3.5 text-zinc-500" strokeWidth={1.75} />
                          </div>
                          <div className="mt-3">
                            <div className="text-sm font-semibold text-zinc-100">
                              SHA-256 WORM &amp; EOD
                            </div>
                            <p className="mt-1 text-xs text-zinc-400">
                              Verify immutable MinIO audit chains and run T+0 settlement recon.
                            </p>
                          </div>
                        </button>
                      </SpotlightCard>
                    </ScrollReveal>

                    <ScrollReveal delayMs={160}>
                      <SpotlightCard className="h-full rounded-xl border border-[#2b283b] bg-[#181622] transition-colors duration-150 hover:border-violet-500/45">
                        <button
                          type="button"
                          onClick={() => setPlaybookOpen(true)}
                          className="flex h-full w-full flex-col justify-between p-4 text-left"
                        >
                          <div className="flex items-center justify-between">
                            <BookOpen className="h-4 w-4 text-violet-300" strokeWidth={1.75} />
                            <ArrowRight className="h-3.5 w-3.5 text-zinc-500" strokeWidth={1.75} />
                          </div>
                          <div className="mt-3">
                            <div className="text-sm font-semibold text-zinc-100">
                              Guided Demo Playbook
                            </div>
                            <p className="mt-1 text-xs text-zinc-400">
                              Load 5 curated banking &amp; chaos scenarios with pre-filled inputs.
                            </p>
                          </div>
                        </button>
                      </SpotlightCard>
                    </ScrollReveal>
                  </div>
                </div>
              </RailwayRailStation>
            </RailwayRailTrack>
          </div>
        )}

        {/* Sub-screen Header when inside Operational Tabs */}
        {activeTab !== 'architecture' && (
          <div key={`tab-${activeTab}`} className="railway-tab-enter space-y-6">
            <div className="flex flex-wrap items-end justify-between gap-3 border-b border-[#262335] pb-4">
              <div className="space-y-1">
                <div className="inline-flex items-center gap-1.5 rounded-md border border-[#2b283b] bg-[#181622] px-2 py-0.5 font-mono text-[11px] text-violet-300">
                  <span>finflow-engine</span>
                  <span className="text-zinc-600">/</span>
                  <span>{currentTabMeta.label.toLowerCase()}</span>
                </div>
                <h1 className="font-editorial text-2xl font-medium tracking-tight text-zinc-100 sm:text-3xl">
                  {currentTabMeta.pageTitle}
                </h1>
                <p className="text-xs text-zinc-400 sm:text-sm">{currentTabMeta.pageSubtitle}</p>
              </div>

              <button
                type="button"
                onClick={() => setActiveTab('architecture')}
                className="inline-flex h-8 items-center gap-1.5 rounded-md border border-[#2b283b] bg-[#181622] px-3 text-xs font-medium text-zinc-300 transition-colors duration-150 hover:border-[#3d3854] hover:text-zinc-100"
              >
                <Layers className="h-3.5 w-3.5 text-violet-400" strokeWidth={1.75} />
                <span>View Canvas</span>
              </button>
            </div>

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
          </div>
        )}
      </main>

      {/* Railway Floating Bottom Dock (md+) */}
      <nav
        aria-label="Floating workspace dock"
        className="fixed bottom-4 left-1/2 z-30 hidden -translate-x-1/2 items-center gap-1 rounded-xl border border-[#2f2b42] bg-[#161421]/95 p-1 shadow-2xl backdrop-blur-md md:flex"
      >
        {TABS.map((tab) => {
          const Icon = tab.icon;
          const active = activeTab === tab.key;
          return (
            <button
              key={tab.key}
              type="button"
              onClick={() => setActiveTab(tab.key)}
              aria-current={active ? 'page' : undefined}
              className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors duration-150 ${
                active
                  ? 'border border-violet-500/35 bg-[#7c3aed]/20 text-violet-200'
                  : 'border border-transparent text-zinc-400 hover:bg-[#211e30] hover:text-zinc-200'
              }`}
            >
              <Icon className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
              <span>{tab.shortLabel}</span>
            </button>
          );
        })}
      </nav>

      {/* Railway Bottom-Right Activity / Cluster Health Popover (lg+) */}
      <div className="fixed right-5 bottom-4 z-30 hidden lg:block">
        {activityOpen && (
          <div className="mb-2 w-72 rounded-xl border border-[#2f2b42] bg-[#181622] p-3.5 shadow-2xl">
            <ServiceHealthBar onChaosClick={() => setActiveTab('chaos')} />
          </div>
        )}
        <button
          type="button"
          onClick={() => setActivityOpen((v) => !v)}
          className="inline-flex h-9 items-center gap-2.5 rounded-lg border border-[#2f2b42] bg-[#161421]/95 px-3 text-xs font-medium text-zinc-200 shadow-lg backdrop-blur-md transition-colors duration-150 hover:border-[#3d3854]"
        >
          <Activity
            className={`h-3.5 w-3.5 ${
              isChaosActive
                ? 'text-amber-400'
                : upCount === 4
                  ? 'text-emerald-400'
                  : 'text-zinc-400'
            }`}
            strokeWidth={1.75}
          />
          <span>Activity</span>
          <span className="font-mono text-[11px] tabular-nums text-zinc-400">{upCount}/4 UP</span>
          {activityOpen ? (
            <ChevronDown className="h-3.5 w-3.5 text-zinc-400" strokeWidth={1.75} />
          ) : (
            <ChevronUp className="h-3.5 w-3.5 text-zinc-400" strokeWidth={1.75} />
          )}
        </button>
      </div>

      {/* Mobile Bottom 5-Tab Navigation Bar (< md) */}
      <nav
        aria-label="Mobile navigation"
        className="fixed inset-x-0 bottom-0 z-30 grid grid-cols-5 border-t border-[#262335] bg-[#13111c]/95 backdrop-blur-md md:hidden"
      >
        {TABS.map((tab) => {
          const Icon = tab.icon;
          const active = activeTab === tab.key;
          return (
            <button
              key={tab.key}
              type="button"
              onClick={() => setActiveTab(tab.key)}
              aria-current={active ? 'page' : undefined}
              className={`flex flex-col items-center justify-center gap-1 py-2 text-[10px] font-medium transition-colors duration-150 ${
                active ? 'text-violet-300' : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <Icon className="h-4 w-4 shrink-0" strokeWidth={1.75} />
              <span className="truncate">{tab.shortLabel}</span>
            </button>
          );
        })}
      </nav>

      <CommandPaletteModal
        open={commandOpen}
        onClose={() => setCommandOpen(false)}
        onNavigateTab={(t) => setActiveTab(t)}
        onOpenPlaybook={() => setPlaybookOpen(true)}
        onSwitchRole={handleRoleChange}
      />

      <DemoPlaybookDrawer
        open={playbookOpen}
        activeScenarioId={activeScenarioId}
        onClose={() => setPlaybookOpen(false)}
        onSelectScenario={handleSelectScenario}
      />
    </div>
  );
}
