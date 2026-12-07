import { Flame, RotateCcw, Sliders } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { getChaosConfig, updateChaosConfig } from '../../lib/api/coreApi';
import { formatDateTime } from '../../lib/format';
import type { ChaosConfigResponse, ChaosMode, ProblemDetail } from '../../types/api';
import type { ChaosFormPreset } from '../../lib/demoScenarios';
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
    activeStyle: 'border-emerald-300 bg-[#ECFDF5] ring-1 ring-emerald-200',
  },
  {
    mode: 'HIGH_LATENCY',
    title: 'High Latency',
    description: 'Delays before DB commit to verify HikariCP connection pool isolation.',
    defaultDelayMs: 1500,
    activeStyle: 'border-amber-300 bg-[#FFFBEB] ring-1 ring-amber-200',
  },
  {
    mode: 'TIMEOUT_AFTER_DEBIT',
    title: 'Timeout After Debit',
    description: 'Commits core debit first, then sleeps (>3000 ms forces 202 PENDING_VERIFY).',
    defaultDelayMs: 5000,
    activeStyle: 'border-amber-300 bg-[#FFFBEB] ring-1 ring-amber-200',
  },
  {
    mode: 'CORE_DOWN',
    title: 'Core Banking Down',
    description: 'Immediate 503 unavailable with zero DB writes; trips Circuit Breaker OPEN.',
    defaultDelayMs: 0,
    activeStyle: 'border-red-300 bg-[#FEF2F2] ring-1 ring-red-200',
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
    <section className="rounded-xl border border-slate-200 bg-white shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-[#FFFBEB] text-[#D97706]">
            <Flame className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-semibold text-slate-900">Fault Injection Control</h2>
              <span className="rounded-md bg-slate-100 px-2 py-0.5 font-mono text-[11px] text-slate-500">
                POST /chaos/config
              </span>
            </div>
            <p className="text-xs text-slate-500">Simulate downstream Core ESB latency and outages</p>
          </div>
        </div>
        {current && (
          <div className="flex items-center gap-2">
            <StatusBadge status={current.mode} />
            <span className="font-mono text-xs tabular-nums text-slate-500">
              {current.delayMs} ms
            </span>
          </div>
        )}
      </div>

      <div className="space-y-5 p-6">
        {problem && <ProblemBanner problem={problem} onDismiss={() => setProblem(null)} />}

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          {MODE_OPTIONS.map((opt) => {
            const active = selectedMode === opt.mode;
            return (
              <button
                key={opt.mode}
                type="button"
                onClick={() => handleSelectMode(opt)}
                className={`flex flex-col items-start gap-1.5 rounded-xl border p-4 text-left transition-colors duration-150 ${
                  active
                    ? opt.activeStyle
                    : 'border-slate-200 bg-white hover:border-slate-300 hover:bg-slate-50/70'
                }`}
              >
                <div className="flex w-full items-center justify-between gap-2">
                  <span className="text-sm font-semibold text-slate-900">{opt.title}</span>
                  <span className="font-mono text-[11px] text-slate-500">{opt.mode}</span>
                </div>
                <p className="text-xs leading-relaxed text-slate-600">{opt.description}</p>
              </button>
            );
          })}
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-slate-200 bg-slate-50/80 px-4 py-3">
          <div className="flex items-center gap-2.5">
            <Sliders className="h-4 w-4 text-slate-400" strokeWidth={1.75} />
            <label htmlFor="chaos-delay-ms" className="text-xs font-medium text-slate-700">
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
              className="h-9 w-28 rounded-lg border border-slate-200 bg-white px-3 text-right font-mono text-xs font-medium tabular-nums text-slate-900"
            />
          </div>

          <div className="flex flex-wrap items-center gap-1.5">
            {DELAY_PRESETS.map((preset) => (
              <button
                key={preset}
                type="button"
                onClick={() => setDelayMs(preset)}
                className={`rounded-md border px-2.5 py-1 font-mono text-xs tabular-nums transition-colors duration-150 ${
                  delayMs === preset
                    ? 'border-[#2563EB] bg-blue-50 font-medium text-[#2563EB]'
                    : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50'
                }`}
              >
                {preset} ms
              </button>
            ))}
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <button
              type="button"
              disabled={saving}
              onClick={() => void handleApply(selectedMode, delayMs)}
              className="inline-flex h-10 items-center gap-2 rounded-lg bg-[#2563EB] px-4 text-sm font-medium text-white shadow-sm transition-colors duration-150 hover:bg-blue-700 active:scale-[0.99] disabled:opacity-50"
            >
              <span>{saving ? 'Applying...' : `Apply ${selectedMode}`}</span>
            </button>

            <button
              type="button"
              disabled={saving}
              onClick={() => void handleApply('NORMAL', 0)}
              className="inline-flex h-10 items-center gap-1.5 rounded-lg border border-emerald-200 bg-[#ECFDF5] px-4 text-sm font-medium text-[#059669] transition-colors duration-150 hover:bg-emerald-100/80 active:scale-[0.99] disabled:opacity-50"
            >
              <RotateCcw className="h-4 w-4" strokeWidth={1.75} />
              <span>Reset to Normal</span>
            </button>
          </div>

          {current && (
            <span className="font-mono text-xs tabular-nums text-slate-400">
              Updated {formatDateTime(current.updatedAt)}
            </span>
          )}
        </div>
      </div>
    </section>
  );
}
