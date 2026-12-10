import { Flame, RotateCcw, Sliders } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { getChaosConfig, updateChaosConfig } from '../../lib/api/coreApi';
import type { ChaosFormPreset } from '../../lib/demoScenarios';
import { formatDateTime } from '../../lib/format';
import type { ChaosConfigResponse, ChaosMode, ProblemDetail } from '../../types/api';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

interface ModeOption {
  mode: ChaosMode;
  title: string;
  description: string;
  defaultDelayMs: number;
  activeStyle: string;
}

const MODE_OPTIONS: ModeOption[] = [
  {
    mode: 'NORMAL',
    title: 'Normal Operation',
    description: 'Healthy ACID ledger commit with 0 ms artificial delay.',
    defaultDelayMs: 0,
    activeStyle: 'border-emerald-500/45 bg-emerald-500/10 ring-1 ring-emerald-500/20',
  },
  {
    mode: 'HIGH_LATENCY',
    title: 'High Latency',
    description: 'Delays before DB commit to verify HikariCP connection pool isolation.',
    defaultDelayMs: 1500,
    activeStyle: 'border-amber-500/45 bg-amber-500/10 ring-1 ring-amber-500/20',
  },
  {
    mode: 'TIMEOUT_AFTER_DEBIT',
    title: 'Timeout After Debit',
    description: 'Commits core debit first, then sleeps (>3000 ms forces 202 PENDING_VERIFY).',
    defaultDelayMs: 5000,
    activeStyle: 'border-amber-500/45 bg-amber-500/10 ring-1 ring-amber-500/20',
  },
  {
    mode: 'CORE_DOWN',
    title: 'Core Banking Down',
    description: 'Immediate 503 unavailable with zero DB writes; trips Circuit Breaker OPEN.',
    defaultDelayMs: 0,
    activeStyle: 'border-red-500/45 bg-red-500/10 ring-1 ring-red-500/20',
  },
];

const DELAY_PRESETS = [0, 1500, 3500, 5000, 10000];

interface ChaosControlPanelProps {
  scenarioPreset?: ChaosFormPreset | null;
}

export function ChaosControlPanel({ scenarioPreset }: ChaosControlPanelProps) {
  const [current, setCurrent] = useState<ChaosConfigResponse | null>(null);
  const [selectedMode, setSelectedMode] = useState<ChaosMode>('NORMAL');
  const [delayMs, setDelayMs] = useState<number>(0);
  const [saving, setSaving] = useState(false);
  const [problem, setProblem] = useState<ProblemDetail | null>(null);

  const loadConfig = useCallback(async () => {
    const res = await getChaosConfig();
    if (res.ok && res.data) {
      setCurrent(res.data);
      setSelectedMode(res.data.mode);
      setDelayMs(res.data.delayMs);
      setProblem(null);
    } else {
      setProblem(res.problem);
    }
  }, []);

  useEffect(() => {
    void loadConfig();
  }, [loadConfig]);

  useEffect(() => {
    if (!scenarioPreset) return;
    setSelectedMode(scenarioPreset.mode);
    setDelayMs(scenarioPreset.delayMs);
    setProblem(null);
  }, [scenarioPreset]);

  const handleSelectMode = (opt: ModeOption) => {
    setSelectedMode(opt.mode);
    setDelayMs(opt.defaultDelayMs);
  };

  const handleApply = async (modeToApply: ChaosMode, delayToApply: number) => {
    const clamped = Math.max(0, Math.min(60000, Math.round(delayToApply)));
    setSaving(true);
    setProblem(null);
    const res = await updateChaosConfig(modeToApply, clamped);
    if (res.ok && res.data) {
      setCurrent(res.data);
      setSelectedMode(res.data.mode);
      setDelayMs(res.data.delayMs);
    } else {
      setProblem(res.problem);
    }
    setSaving(false);
  };

  return (
    <section className="rounded-xl border border-zinc-800/90 bg-[#111115]">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-zinc-800/80 px-4 py-3.5 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-amber-500/25 bg-amber-500/10 text-amber-400">
            <Flame className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-sm font-semibold text-zinc-100">Fault Injection Control</h2>
              <span className="rounded border border-zinc-800 bg-zinc-900 px-2 py-0.5 font-mono text-[11px] text-zinc-400">
                POST /chaos/config
              </span>
            </div>
            <p className="text-xs text-zinc-400">Simulate downstream Core ESB latency and outages</p>
          </div>
        </div>
        {current && (
          <div className="flex items-center gap-2">
            <StatusBadge status={current.mode} />
            <span className="font-mono text-xs tabular-nums text-zinc-400">
              {current.delayMs} ms
            </span>
          </div>
        )}
      </div>

      <div className="space-y-4 p-4 sm:space-y-5 sm:p-5">
        {problem && <ProblemBanner problem={problem} onDismiss={() => setProblem(null)} />}

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          {MODE_OPTIONS.map((opt) => {
            const active = selectedMode === opt.mode;
            return (
              <button
                key={opt.mode}
                type="button"
                onClick={() => handleSelectMode(opt)}
                className={`flex flex-col items-start gap-1.5 rounded-xl border p-3.5 text-left transition-colors duration-150 sm:p-4 ${
                  active
                    ? opt.activeStyle
                    : 'border-zinc-800 bg-zinc-950/60 hover:border-zinc-700 hover:bg-zinc-900/70'
                }`}
              >
                <div className="flex w-full flex-wrap items-center justify-between gap-1.5">
                  <span className="text-sm font-semibold text-zinc-100">{opt.title}</span>
                  <span className="font-mono text-[11px] text-zinc-400">{opt.mode}</span>
                </div>
                <p className="text-xs leading-relaxed text-zinc-400">{opt.description}</p>
              </button>
            );
          })}
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-zinc-800/90 bg-zinc-950/70 px-3.5 py-3 sm:px-4">
          <div className="flex flex-wrap items-center gap-2.5">
            <Sliders className="h-4 w-4 shrink-0 text-zinc-400" strokeWidth={1.75} />
            <label htmlFor="chaos-delay-ms" className="text-xs font-medium text-zinc-300">
              Artificial Delay (ms)
            </label>
            <input
              id="chaos-delay-ms"
              type="number"
              min={0}
              max={60000}
              step={100}
              value={delayMs}
              onChange={(e) => setDelayMs(Number(e.target.value) || 0)}
              className="h-9 w-24 rounded-lg border border-zinc-800 bg-zinc-900 px-3 text-right font-mono text-xs font-medium tabular-nums text-zinc-100 sm:w-28"
            />
          </div>

          <div className="flex flex-wrap items-center gap-1.5">
            {DELAY_PRESETS.map((preset) => (
              <button
                key={preset}
                type="button"
                onClick={() => setDelayMs(preset)}
                className={`rounded border px-2.5 py-1 font-mono text-xs tabular-nums transition-colors duration-150 ${
                  delayMs === preset
                    ? 'border-emerald-500/40 bg-emerald-500/12 font-medium text-emerald-300'
                    : 'border-zinc-800 bg-zinc-900 text-zinc-400 hover:border-zinc-700 hover:text-zinc-200'
                }`}
              >
                {preset} ms
              </button>
            ))}
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex w-full flex-col gap-2 sm:w-auto sm:flex-row sm:flex-wrap sm:items-center sm:gap-2.5">
            <button
              type="button"
              disabled={saving}
              onClick={() => void handleApply(selectedMode, delayMs)}
              className="inline-flex h-10 w-full items-center justify-center gap-2 rounded-lg bg-emerald-500 px-4 text-sm font-semibold text-zinc-950 transition-colors duration-150 hover:bg-emerald-400 active:scale-[0.99] disabled:opacity-50 sm:w-auto"
            >
              <span>{saving ? 'Applying...' : `Apply ${selectedMode}`}</span>
            </button>

            <button
              type="button"
              disabled={saving}
              onClick={() => void handleApply('NORMAL', 0)}
              className="inline-flex h-10 w-full items-center justify-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-900 px-4 text-sm font-medium text-zinc-200 transition-colors duration-150 hover:border-zinc-700 hover:bg-zinc-800 active:scale-[0.99] disabled:opacity-50 sm:w-auto"
            >
              <RotateCcw className="h-4 w-4 text-emerald-400" strokeWidth={1.75} />
              <span>Reset to Normal</span>
            </button>
          </div>

          {current && (
            <span className="font-mono text-xs tabular-nums text-zinc-500">
              Updated {formatDateTime(current.updatedAt)}
            </span>
          )}
        </div>
      </div>
    </section>
  );
}
