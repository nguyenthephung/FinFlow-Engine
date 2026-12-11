import { AlertTriangle, Server } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { resolveApiUrl } from '../../lib/api/baseUrl';
import { getChaosConfig } from '../../lib/api/coreApi';
import type { ChaosConfigResponse } from '../../types/api';

interface ServiceNode {
  key: 'payment' | 'core' | 'notification' | 'audit';
  label: string;
  port: string;
  healthPath: string;
}

const SERVICES: ServiceNode[] = [
  { key: 'payment', label: 'Payment', port: '8081', healthPath: '/ops/payment/actuator/health' },
  { key: 'core', label: 'Core ESB', port: '8082', healthPath: '/ops/core/actuator/health' },
  { key: 'notification', label: 'Notify', port: '8083', healthPath: '/ops/notification/actuator/health' },
  { key: 'audit', label: 'Audit', port: '8084', healthPath: '/ops/audit/actuator/health' },
];

type HealthState = 'UP' | 'DOWN' | 'CHECKING';

interface ServiceHealthBarProps {
  onChaosClick?: () => void;
}

export function ServiceHealthBar({ onChaosClick }: ServiceHealthBarProps) {
  const [health, setHealth] = useState<Record<string, HealthState>>({
    payment: 'CHECKING',
    core: 'CHECKING',
    notification: 'CHECKING',
    audit: 'CHECKING',
  });
  const [chaos, setChaos] = useState<ChaosConfigResponse | null>(null);

  const poll = useCallback(async () => {
    const healthChecks = SERVICES.map(async (svc) => {
      try {
        const res = await fetch(resolveApiUrl(svc.healthPath), { method: 'GET' });
        if (!res.ok) return [svc.key, 'DOWN'] as const;
        const body = (await res.json()) as { status?: string };
        return [svc.key, body.status === 'UP' ? 'UP' : 'DOWN'] as const;
      } catch {
        return [svc.key, 'DOWN'] as const;
      }
    });

    const [results, chaosRes] = await Promise.all([
      Promise.all(healthChecks),
      getChaosConfig(),
    ]);

    const nextHealth: Record<string, HealthState> = {};
    for (const [k, v] of results) {
      nextHealth[k] = v;
    }
    setHealth(nextHealth);
    if (chaosRes.ok && chaosRes.data) {
      setChaos(chaosRes.data);
    }
  }, []);

  useEffect(() => {
    void poll();
    const id = window.setInterval(() => {
      void poll();
    }, 5000);
    return () => window.clearInterval(id);
  }, [poll]);

  const upCount = Object.values(health).filter((s) => s === 'UP').length;
  const isChaosActive = chaos !== null && chaos.mode !== 'NORMAL';
  const isCoreDown = chaos?.mode === 'CORE_DOWN';

  return (
    <div className="space-y-2.5">
      {isChaosActive && chaos && (
        <button
          type="button"
          onClick={onChaosClick}
          className={`flex w-full items-center gap-2 rounded-lg border px-2.5 py-2 text-left text-xs font-medium transition-colors duration-150 ${
            isCoreDown
              ? 'border-red-500/35 bg-red-500/12 text-red-300 hover:bg-red-500/20'
              : 'border-amber-500/35 bg-amber-500/12 text-amber-300 hover:bg-amber-500/20'
          }`}
          title="Click to open Chaos & Resilience controls"
        >
          <AlertTriangle className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
          <div className="min-w-0 flex-1">
            <div className="truncate font-semibold">Chaos: {chaos.mode}</div>
            {chaos.delayMs > 0 && (
              <div className="font-mono text-[11px] tabular-nums opacity-85">
                {chaos.delayMs} ms delay
              </div>
            )}
          </div>
        </button>
      )}

      <div
        className="rounded-lg border border-[#2b283b] bg-[#13111c] p-3"
        aria-label="Microservices status"
      >
        <div className="mb-2 flex items-center justify-between">
          <span className="inline-flex items-center gap-1.5 text-[11px] font-medium uppercase tracking-wide text-zinc-400">
            <Server className="h-3 w-3 text-violet-400" strokeWidth={1.75} />
            Cluster Mesh
          </span>
          <span className="font-mono text-[11px] font-medium tabular-nums text-emerald-400">
            {upCount}/4 UP
          </span>
        </div>

        <div className="grid grid-cols-2 gap-1.5 sm:grid-cols-4 lg:grid-cols-2">
          {SERVICES.map((svc) => {
            const st = health[svc.key] ?? 'CHECKING';
            const dotColor =
              st === 'UP'
                ? 'bg-emerald-400'
                : st === 'DOWN'
                  ? 'bg-red-400'
                  : 'bg-zinc-500';
            return (
              <div
                key={svc.key}
                title={`${svc.label} (:${svc.port}) — ${st}`}
                className="flex items-center justify-between rounded border border-[#2b283b] bg-[#181622] px-2.5 py-1.5"
              >
                <span className="inline-flex items-center gap-1.5 truncate text-[11px] font-medium text-zinc-200">
                  <span className={`h-1.5 w-1.5 shrink-0 rounded-full ${dotColor}`} />
                  <span className="truncate">{svc.label}</span>
                </span>
                <span className="font-mono text-[10px] tabular-nums text-zinc-500">
                  {svc.port}
                </span>
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
}
