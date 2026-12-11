import {
  AlertTriangle,
  ArrowRightLeft,
  Bell,
  Box,
  CheckCircle2,
  Database,
  Flame,
  Layers,
  LayoutGrid,
  Lock,
  Maximize2,
  Minus,
  Plus,
  RefreshCw,
  Server,
  ShieldAlert,
  ShieldCheck,
  XCircle,
} from 'lucide-react';
import { useCallback, useEffect, useState, type PointerEvent } from 'react';
import { getChaosConfig } from '../../lib/api/coreApi';
import { getResilienceStatus } from '../../lib/api/paymentApi';
import type { ChaosMode } from '../../types/api';
import { Architecture3DStage } from './Architecture3DStage';

function onNodePointerMove(e: PointerEvent<HTMLButtonElement>) {
  if (e.pointerType !== 'mouse') return;
  const rect = e.currentTarget.getBoundingClientRect();
  e.currentTarget.style.setProperty('--spot-x', `${(e.clientX - rect.left).toFixed(0)}px`);
  e.currentTarget.style.setProperty('--spot-y', `${(e.clientY - rect.top).toFixed(0)}px`);
  e.currentTarget.style.setProperty('--spot-opacity', '1');
}

function onNodePointerLeave(e: PointerEvent<HTMLButtonElement>) {
  e.currentTarget.style.setProperty('--spot-opacity', '0');
}

export type ClusterHealthMap = Record<'payment' | 'core' | 'notification' | 'audit', 'UP' | 'DOWN' | 'CHECKING'>;

interface RailwayTopologyCanvasProps {
  pulseNonce?: number;
  health: ClusterHealthMap;
  onSync?: () => void;
  onOpenCreate: () => void;
  onNavigateTab: (tab: 'transfer' | 'chaos' | 'xray' | 'audit') => void;
}

export function RailwayTopologyCanvas({
  pulseNonce = 0,
  health,
  onSync,
  onOpenCreate,
  onNavigateTab,
}: RailwayTopologyCanvasProps) {
  const [viewKind, setViewKind] = useState<'canvas' | '3d'>('canvas');
  const [showGrid, setShowGrid] = useState(true);
  const [zoom, setZoom] = useState(1);
  const [chaosMode, setChaosMode] = useState<ChaosMode>('NORMAL');
  const [chaosDelayMs, setChaosDelayMs] = useState(0);
  const [breakerState, setBreakerState] = useState<string>('CLOSED');
  const [syncing, setSyncing] = useState(false);
  const [transferFlash, setTransferFlash] = useState(false);

  useEffect(() => {
    if (pulseNonce <= 0) return;
    setTransferFlash(true);
    const t = window.setTimeout(() => setTransferFlash(false), 1200);
    return () => window.clearTimeout(t);
  }, [pulseNonce]);

  const pollTelemetry = useCallback(async () => {
    const [chaosRes, cbRes] = await Promise.all([getChaosConfig(), getResilienceStatus()]);
    if (chaosRes.ok && chaosRes.data) {
      setChaosMode(chaosRes.data.mode);
      setChaosDelayMs(chaosRes.data.delayMs);
    }
    if (cbRes.ok && cbRes.data) {
      setBreakerState(cbRes.data.circuitBreaker.state);
    }
  }, []);

  useEffect(() => {
    void pollTelemetry();
    const id = window.setInterval(() => {
      void pollTelemetry();
    }, 3000);
    return () => window.clearInterval(id);
  }, [pollTelemetry]);

  const handleManualSync = async () => {
    setSyncing(true);
    await pollTelemetry();
    onSync?.();
    window.setTimeout(() => setSyncing(false), 350);
  };

  if (viewKind === '3d') {
    return (
      <div className="space-y-2">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="inline-flex rounded-md border border-[#2b283b] bg-[#181622] p-0.5 text-xs">
            <button
              type="button"
              onClick={() => setViewKind('canvas')}
              className="rounded px-2.5 py-1 font-medium text-zinc-400 transition-colors duration-150 hover:text-zinc-100"
            >
              Architecture Canvas
            </button>
            <button
              type="button"
              onClick={() => setViewKind('3d')}
              className="rounded bg-[#7c3aed]/25 px-2.5 py-1 font-medium text-violet-200"
            >
              3D WebGL
            </button>
          </div>
          <button
            type="button"
            onClick={onOpenCreate}
            className="inline-flex h-8 items-center gap-1.5 rounded-md border border-[#2b283b] bg-[#181622] px-3 text-xs font-medium text-zinc-200 transition-colors duration-150 hover:border-[#3d3854]"
          >
            <Plus className="h-3.5 w-3.5" strokeWidth={1.75} />
            <span>Create</span>
          </button>
        </div>
        <Architecture3DStage pulseNonce={pulseNonce} onOpenChaos={() => onNavigateTab('chaos')} />
      </div>
    );
  }

  const isBlocked =
    chaosMode === 'CORE_DOWN' || breakerState === 'OPEN' || breakerState === 'FORCED_OPEN';
  const isDegraded =
    !isBlocked &&
    (chaosMode === 'HIGH_LATENCY' ||
      chaosMode === 'TIMEOUT_AFTER_DEBIT' ||
      breakerState === 'HALF_OPEN');

  const paymentStatus = health.payment;
  const coreStatus = isBlocked ? 'DOWN' : health.core;
  const notifyStatus = health.notification;
  const auditStatus = health.audit;

  const renderNodeStatus = (
    status: 'UP' | 'DOWN' | 'CHECKING',
    onlineText: string,
    degraded = false,
  ) => {
    if (status === 'DOWN') {
      return (
        <div className="flex items-center gap-1.5 text-[11px] font-medium text-red-400">
          <XCircle className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
          <span className="truncate">Unavailable · Fail-Fast</span>
        </div>
      );
    }
    if (degraded) {
      return (
        <div className="flex items-center gap-1.5 text-[11px] font-medium text-amber-400">
          <AlertTriangle className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
          <span className="truncate font-mono tabular-nums">
            {chaosMode} (+{chaosDelayMs}ms)
          </span>
        </div>
      );
    }
    if (status === 'CHECKING') {
      return (
        <div className="flex items-center gap-1.5 text-[11px] text-zinc-400">
          <span className="h-2 w-2 rounded-full bg-zinc-500" />
          <span className="truncate">Checking health...</span>
        </div>
      );
    }
    return (
      <div className="flex items-center gap-1.5 text-[11px] font-medium text-emerald-400">
        <CheckCircle2 className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
        <span className="truncate">{onlineText}</span>
      </div>
    );
  };

  return (
    <section
      aria-label="Railway architecture topology canvas"
      className={`relative overflow-hidden rounded-xl border border-[#2b283b] ${
        showGrid ? 'railway-sub-dots' : 'bg-[#0e0c16]'
      }`}
    >
      {/* Top Floating Canvas Bar (Left: Grid/Zoom/3D, Right: Sync/+ Create) */}
      <div className="relative z-10 flex flex-wrap items-center justify-between gap-2 border-b border-white/[0.05] bg-[#13111c]/80 px-3 py-2.5 backdrop-blur-xs sm:px-4">
        <div className="flex flex-wrap items-center gap-1.5">
          {/* Railway Canvas Left Control Rail */}
          <div className="inline-flex items-center rounded-md border border-[#2b283b] bg-[#181622] p-0.5">
            <button
              type="button"
              onClick={() => setShowGrid((g) => !g)}
              title="Toggle dot grid"
              aria-label="Toggle dot grid"
              className={`inline-flex h-7 w-7 items-center justify-center rounded transition-colors duration-150 ${
                showGrid ? 'bg-[#2a273b] text-zinc-100' : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <LayoutGrid className="h-3.5 w-3.5" strokeWidth={1.75} />
            </button>
            <button
              type="button"
              onClick={() => setZoom((z) => Math.min(1.12, +(z + 0.06).toFixed(2)))}
              title="Zoom in"
              aria-label="Zoom in"
              className="hidden h-7 w-7 items-center justify-center rounded text-zinc-400 transition-colors duration-150 hover:text-zinc-100 sm:inline-flex"
            >
              <Plus className="h-3.5 w-3.5" strokeWidth={1.75} />
            </button>
            <button
              type="button"
              onClick={() => setZoom((z) => Math.max(0.88, +(z - 0.06).toFixed(2)))}
              title="Zoom out"
              aria-label="Zoom out"
              className="hidden h-7 w-7 items-center justify-center rounded text-zinc-400 transition-colors duration-150 hover:text-zinc-100 sm:inline-flex"
            >
              <Minus className="h-3.5 w-3.5" strokeWidth={1.75} />
            </button>
            <button
              type="button"
              onClick={() => setZoom(1)}
              title="Reset zoom"
              aria-label="Reset zoom"
              className="hidden h-7 w-7 items-center justify-center rounded text-zinc-400 transition-colors duration-150 hover:text-zinc-100 sm:inline-flex"
            >
              <Maximize2 className="h-3.5 w-3.5" strokeWidth={1.75} />
            </button>
          </div>

          <div className="inline-flex items-center rounded-md border border-[#2b283b] bg-[#181622] p-0.5 text-[11px]">
            <button
              type="button"
              onClick={() => setViewKind('canvas')}
              className="rounded bg-[#7c3aed]/25 px-2.5 py-1 font-medium text-violet-200"
            >
              2D Canvas
            </button>
            <button
              type="button"
              onClick={() => setViewKind('3d')}
              className="inline-flex items-center gap-1 rounded px-2.5 py-1 font-medium text-zinc-400 transition-colors duration-150 hover:text-zinc-100"
            >
              <Box className="h-3 w-3" strokeWidth={1.75} />
              <span>3D</span>
            </button>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => void handleManualSync()}
            className="inline-flex h-8 items-center gap-1.5 rounded-md border border-[#2b283b] bg-[#181622] px-3 text-xs font-medium text-zinc-200 transition-colors duration-150 hover:border-[#3d3854] hover:bg-[#1f1c2d]"
          >
            <RefreshCw className={`h-3.5 w-3.5 text-zinc-400 ${syncing ? 'animate-spin' : ''}`} strokeWidth={1.75} />
            <span>Sync</span>
          </button>

          <button
            type="button"
            onClick={onOpenCreate}
            className="inline-flex h-8 items-center gap-1.5 rounded-md border border-[#2b283b] bg-[#181622] px-3 text-xs font-medium text-zinc-100 transition-colors duration-150 hover:border-violet-500/45 hover:bg-[#211e30]"
          >
            <Plus className="h-3.5 w-3.5 text-violet-400" strokeWidth={1.75} />
            <span>Create</span>
          </button>
        </div>
      </div>

      {/* Canvas Workspace */}
      <div
        className="overflow-hidden p-4 sm:p-6"
        style={{
          transform: zoom !== 1 ? `scale(${zoom})` : undefined,
          transformOrigin: 'top center',
        }}
      >
        <div className="mx-auto flex max-w-6xl flex-col gap-5">
          {/* PLANE 1: Synchronous Money Plane Group Box (Railway "Backend" Group style) */}
          <div className="rounded-xl border border-[#2b283b] bg-[#14121f]/80 p-3.5 sm:p-5">
            <div className="mb-3.5 flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 text-xs font-medium text-zinc-300">
                <Layers className="h-3.5 w-3.5 text-emerald-400" strokeWidth={1.75} />
                <span>Sync Money Plane</span>
                <span className="rounded border border-[#2b283b] bg-[#181622] px-1.5 py-0.5 font-mono text-[10px] text-zinc-400">
                  TX1 → HTTP → TX2
                </span>
              </div>
              <span className="font-mono text-[11px] text-zinc-500">
                Zero Money Loss · Zero Duplicate Debit
              </span>
            </div>

            {/* 3-Node Horizontal Flow on lg+, clean stacked on mobile */}
            <div className="grid grid-cols-1 items-center gap-3 lg:grid-cols-[1fr_auto_1.2fr_auto_1.2fr]">
              {/* Node 1: Redis Lock */}
              <button
                type="button"
                onClick={() => onNavigateTab('transfer')}
                onPointerMove={onNodePointerMove}
                onPointerLeave={onNodePointerLeave}
                className="railway-spotlight group flex flex-col justify-between rounded-lg border border-[#2b283b] bg-[#181622] p-3.5 text-left transition-colors duration-150 hover:border-violet-500/45 hover:bg-[#1d1a2a] active:scale-[0.99]"
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <div className="flex h-7 w-7 items-center justify-center rounded-md border border-red-500/25 bg-red-500/10 text-red-400">
                      <Lock className="h-3.5 w-3.5" strokeWidth={1.75} />
                    </div>
                    <span className="text-sm font-semibold text-zinc-100">redis-lock</span>
                  </div>
                  <span className="font-mono text-[10px] text-zinc-500">:6379</span>
                </div>
                <div className="mt-1.5 truncate font-mono text-[11px] text-zinc-400">
                  redisson-fail-open.internal
                </div>
                <div className="mt-3 border-t border-white/[0.06] pt-2.5">
                  {renderNodeStatus('UP', 'Contention guard active')}
                </div>
              </button>

              {/* Connector: Redis <-> Payment with animated stream dot */}
              <div className="relative flex items-center justify-center lg:px-1">
                <div
                  aria-hidden="true"
                  className="pointer-events-none absolute inset-x-0 top-1/2 hidden h-px -translate-y-1/2 overflow-hidden bg-emerald-500/20 lg:block"
                >
                  <span className="railway-stream-dot-x block h-1 w-2 -translate-y-[1.5px] rounded-full bg-emerald-400" />
                </div>
                <div className="relative inline-flex items-center gap-1.5 rounded-full border border-[#2b283b] bg-[#181622] px-2.5 py-1 font-mono text-[10px] text-zinc-400">
                  <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" />
                  <span>RLock</span>
                </div>
              </div>

              {/* Node 2: payment-service */}
              <button
                type="button"
                onClick={() => onNavigateTab('transfer')}
                onPointerMove={onNodePointerMove}
                onPointerLeave={onNodePointerLeave}
                className={`railway-spotlight group flex flex-col justify-between rounded-lg border p-3.5 text-left transition-colors duration-150 active:scale-[0.99] ${
                  transferFlash
                    ? 'border-emerald-400/70 bg-[#1d2229]'
                    : 'border-[#2b283b] bg-[#181622] hover:border-violet-500/45 hover:bg-[#1d1a2a]'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <div className="flex h-7 w-7 items-center justify-center rounded-md border border-violet-500/30 bg-violet-500/15 text-violet-300">
                      <ArrowRightLeft className="h-3.5 w-3.5" strokeWidth={1.75} />
                    </div>
                    <span className="text-sm font-semibold text-zinc-100">payment-service</span>
                  </div>
                  <span className="font-mono text-[10px] text-zinc-500">:8081</span>
                </div>
                <div className="mt-1.5 truncate font-mono text-[11px] text-zinc-400">
                  payment-api.finflow.internal
                </div>
                <div className="mt-3 border-t border-white/[0.06] pt-2.5">
                  {renderNodeStatus(paymentStatus, 'Online · Idempotent TX1/TX2')}
                </div>
              </button>

              {/* Connector: Payment <-> Core ESB (Railway Screenshot 4 Signature Protocol Pill + Flowing Dots!) */}
              <button
                type="button"
                onClick={() => onNavigateTab('chaos')}
                title="Click to open Chaos & Circuit Breaker controls"
                className="group relative flex items-center justify-center py-1 lg:px-1"
              >
                <div
                  aria-hidden="true"
                  className={`pointer-events-none absolute inset-x-0 top-1/2 hidden h-px -translate-y-1/2 overflow-hidden lg:block ${
                    isBlocked
                      ? 'bg-red-500/30'
                      : isDegraded
                        ? 'bg-amber-500/25'
                        : 'bg-emerald-500/30'
                  }`}
                >
                  {!isBlocked && (
                    <span
                      style={{ animationDuration: isDegraded ? '3.2s' : '1.4s' }}
                      className={`railway-stream-dot-x block h-1 w-2.5 -translate-y-[1.5px] rounded-full ${
                        isDegraded ? 'bg-amber-400' : 'bg-emerald-400'
                      }`}
                    />
                  )}
                </div>
                <div
                  className={`relative inline-flex items-center gap-1.5 rounded-full border px-3 py-1 font-mono text-[10px] font-medium transition-colors duration-150 ${
                    isBlocked
                      ? 'border-red-500/40 bg-[#23141b] text-red-300'
                      : isDegraded
                        ? 'border-amber-500/40 bg-[#221b14] text-amber-300'
                        : 'border-emerald-500/40 bg-[#12221c] text-emerald-300'
                  }`}
                >
                  {isBlocked ? (
                    <ShieldAlert className="h-3 w-3 shrink-0" strokeWidth={1.75} />
                  ) : isDegraded ? (
                    <Flame className="h-3 w-3 shrink-0" strokeWidth={1.75} />
                  ) : (
                    <CheckCircle2 className="h-3 w-3 shrink-0" strokeWidth={1.75} />
                  )}
                  <span className="whitespace-nowrap tabular-nums">
                    {isBlocked
                      ? `Breaker ${breakerState} | 503`
                      : isDegraded
                        ? `HTTP:8082 | +${chaosDelayMs}ms`
                        : 'HTTP:8082 | ACID | CLOSED'}
                  </span>
                </div>
              </button>

              {/* Node 3: mock-core-esb */}
              <button
                type="button"
                onClick={() => onNavigateTab('chaos')}
                onPointerMove={onNodePointerMove}
                onPointerLeave={onNodePointerLeave}
                className={`railway-spotlight group flex flex-col justify-between rounded-lg border p-3.5 text-left transition-colors duration-150 active:scale-[0.99] ${
                  isBlocked
                    ? 'border-red-500/40 bg-red-950/20 hover:border-red-500/60'
                    : isDegraded
                      ? 'border-amber-500/40 bg-amber-950/15 hover:border-amber-500/60'
                      : transferFlash
                        ? 'border-emerald-400/70 bg-[#14201c]'
                        : 'border-[#2b283b] bg-[#181622] hover:border-violet-500/45 hover:bg-[#1d1a2a]'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <div className="flex h-7 w-7 items-center justify-center rounded-md border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
                      <Database className="h-3.5 w-3.5" strokeWidth={1.75} />
                    </div>
                    <span className="text-sm font-semibold text-zinc-100">mock-core-esb</span>
                  </div>
                  <span className="font-mono text-[10px] text-zinc-500">:8082</span>
                </div>
                <div className="mt-1.5 truncate font-mono text-[11px] text-zinc-400">
                  core-ledger.finflow.internal
                </div>
                <div className="mt-3 border-t border-white/[0.06] pt-2.5">
                  {renderNodeStatus(coreStatus, 'Online · ACID Source of Truth', isDegraded)}
                </div>
              </button>
            </div>
          </div>

          {/* PLANE 2: Asynchronous Event Plane */}
          <div className="rounded-xl border border-[#2b283b] bg-[#14121f]/80 p-3.5 sm:p-5">
            <div className="mb-3.5 flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 text-xs font-medium text-zinc-300">
                <Server className="h-3.5 w-3.5 text-violet-400" strokeWidth={1.75} />
                <span>Async Event Plane</span>
                <span className="rounded border border-[#2b283b] bg-[#181622] px-1.5 py-0.5 font-mono text-[10px] text-zinc-400">
                  Outbox → Kafka → Consumers
                </span>
              </div>
              <span className="font-mono text-[11px] text-zinc-500">
                W3C traceparent Propagated
              </span>
            </div>

            <div className="grid grid-cols-1 items-center gap-3 lg:grid-cols-[1.15fr_auto_1.15fr_1.15fr]">
              {/* Node 4: Kafka KRaft */}
              <button
                type="button"
                onClick={() => onNavigateTab('xray')}
                onPointerMove={onNodePointerMove}
                onPointerLeave={onNodePointerLeave}
                className="railway-spotlight group flex flex-col justify-between rounded-lg border border-[#2b283b] bg-[#181622] p-3.5 text-left transition-colors duration-150 hover:border-violet-500/45 hover:bg-[#1d1a2a] active:scale-[0.99]"
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <div className="flex h-7 w-7 items-center justify-center rounded-md border border-sky-500/25 bg-sky-500/10 text-sky-400">
                      <Layers className="h-3.5 w-3.5" strokeWidth={1.75} />
                    </div>
                    <span className="text-sm font-semibold text-zinc-100">kafka-kraft</span>
                  </div>
                  <span className="font-mono text-[10px] text-zinc-500">:9092</span>
                </div>
                <div className="mt-1.5 truncate font-mono text-[11px] text-zinc-400">
                  transfer.events · audit.events
                </div>
                <div className="mt-3 border-t border-white/[0.06] pt-2.5">
                  {renderNodeStatus('UP', 'Outbox Relay streaming')}
                </div>
              </button>

              {/* Connector Pill with animated stream */}
              <div className="relative flex items-center justify-center lg:px-1">
                <div
                  aria-hidden="true"
                  className="pointer-events-none absolute inset-x-0 top-1/2 hidden h-px -translate-y-1/2 overflow-hidden bg-violet-500/25 lg:block"
                >
                  <span className="railway-stream-dot-x block h-1 w-2 -translate-y-[1.5px] rounded-full bg-violet-400" />
                </div>
                <div className="relative inline-flex items-center gap-1.5 rounded-full border border-[#2b283b] bg-[#181622] px-2.5 py-1 font-mono text-[10px] text-zinc-400">
                  <span className="h-1.5 w-1.5 rounded-full bg-violet-400" />
                  <span>Pub/Sub</span>
                </div>
              </div>

              {/* Node 5: notification-service */}
              <button
                type="button"
                onClick={() => onNavigateTab('transfer')}
                onPointerMove={onNodePointerMove}
                onPointerLeave={onNodePointerLeave}
                className="railway-spotlight group flex flex-col justify-between rounded-lg border border-[#2b283b] bg-[#181622] p-3.5 text-left transition-colors duration-150 hover:border-violet-500/45 hover:bg-[#1d1a2a] active:scale-[0.99]"
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <div className="flex h-7 w-7 items-center justify-center rounded-md border border-sky-500/25 bg-sky-500/10 text-sky-400">
                      <Bell className="h-3.5 w-3.5" strokeWidth={1.75} />
                    </div>
                    <span className="text-sm font-semibold text-zinc-100">notification-svc</span>
                  </div>
                  <span className="font-mono text-[10px] text-zinc-500">:8083</span>
                </div>
                <div className="mt-1.5 truncate font-mono text-[11px] text-zinc-400">
                  stomp-ws.finflow.internal
                </div>
                <div className="mt-3 border-t border-white/[0.06] pt-2.5">
                  {renderNodeStatus(notifyStatus, 'Online · STOMP + DLT')}
                </div>
              </button>

              {/* Node 6: audit-service */}
              <button
                type="button"
                onClick={() => onNavigateTab('audit')}
                onPointerMove={onNodePointerMove}
                onPointerLeave={onNodePointerLeave}
                className="railway-spotlight group flex flex-col justify-between rounded-lg border border-[#2b283b] bg-[#181622] p-3.5 text-left transition-colors duration-150 hover:border-violet-500/45 hover:bg-[#1d1a2a] active:scale-[0.99]"
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <div className="flex h-7 w-7 items-center justify-center rounded-md border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
                      <ShieldCheck className="h-3.5 w-3.5" strokeWidth={1.75} />
                    </div>
                    <span className="text-sm font-semibold text-zinc-100">audit-service</span>
                  </div>
                  <span className="font-mono text-[10px] text-zinc-500">:8084</span>
                </div>
                <div className="mt-1.5 truncate font-mono text-[11px] text-zinc-400">
                  worm-minio.finflow.internal
                </div>
                <div className="mt-3 border-t border-white/[0.06] pt-2.5">
                  {renderNodeStatus(auditStatus, 'Online · SHA-256 WORM')}
                </div>
              </button>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
}
