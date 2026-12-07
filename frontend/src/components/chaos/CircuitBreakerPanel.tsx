import { Activity, RefreshCw, Shield } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { getResilienceStatus } from '../../lib/api/paymentApi';
import { formatTimestamp } from '../../lib/format';
import type { ProblemDetail, ResilienceStatusResponse } from '../../types/api';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

export function CircuitBreakerPanel() {
  const [status, setStatus] = useState<ResilienceStatusResponse | null>(null);
  const [error, setError] = useState<ProblemDetail | null>(null);
  const [polling, setPolling] = useState(true);

  const fetchStatus = useCallback(async () => {
    const res = await getResilienceStatus();
    if (res.ok && res.data) {
      setStatus(res.data);
      setError(null);
    } else {
      setError(res.problem);
    }
  }, []);

  useEffect(() => {
    void fetchStatus();
    if (!polling) return;
    const id = window.setInterval(() => {
      void fetchStatus();
    }, 2000);
    return () => window.clearInterval(id);
  }, [fetchStatus, polling]);

  const cb = status?.circuitBreaker;
  const bh = status?.bulkhead;

  const cbForceTone =
    cb?.state === 'OPEN' || cb?.state === 'FORCED_OPEN'
      ? 'red'
      : cb?.state === 'HALF_OPEN'
        ? 'amber'
        : 'emerald';

  const usedPermits = bh ? bh.maxAllowedConcurrentCalls - bh.availableConcurrentCalls : 0;
  const usedPct =
    bh && bh.maxAllowedConcurrentCalls > 0
      ? Math.round((usedPermits / bh.maxAllowedConcurrentCalls) * 100)
      : 0;

  return (
    <section className="rounded-xl border border-slate-200 bg-white shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-blue-50 text-[#2563EB]">
            <Shield className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-semibold text-slate-900">Circuit Breaker & Bulkhead</h2>
              <span className="rounded-md bg-slate-100 px-2 py-0.5 font-mono text-[11px] text-slate-500">
                coreTransfer
              </span>
            </div>
            <p className="text-xs text-slate-500">Live Resilience4j protection metrics</p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => setPolling((p) => !p)}
            className={`inline-flex h-8 items-center gap-1.5 rounded-lg border px-3 text-xs font-medium transition-colors duration-150 ${
              polling
                ? 'border-emerald-200 bg-[#ECFDF5] text-[#059669]'
                : 'border-slate-200 bg-white text-slate-600'
            }`}
          >
            <Activity className="h-3.5 w-3.5" strokeWidth={1.75} />
            <span>{polling ? 'Live (2s)' : 'Paused'}</span>
          </button>
          <button
            type="button"
            onClick={() => void fetchStatus()}
            aria-label="Refresh resilience telemetry"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-slate-200 bg-white text-slate-500 hover:bg-slate-50 hover:text-slate-700"
          >
            <RefreshCw className="h-3.5 w-3.5" strokeWidth={1.75} />
          </button>
        </div>
      </div>

      <div className="space-y-5 p-6">
        {error && <ProblemBanner problem={error} />}

        {/* Circuit Breaker State Banner */}
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-slate-50/70 px-4 py-3.5">
          <div className="space-y-0.5">
            <div className="text-xs font-medium text-slate-500">Circuit Breaker State</div>
            <div className="text-xs text-slate-600">
              Trips OPEN at{' '}
              <span className="font-mono font-medium tabular-nums text-slate-800">
                {cb ? `${cb.failureRateThreshold.toFixed(0)}%` : '50%'}
              </span>{' '}
              failure rate over{' '}
              <span className="font-mono font-medium tabular-nums text-slate-800">
                {cb ? cb.slidingWindowSize : 10}
              </span>{' '}
              calls
            </div>
          </div>
          {cb ? (
            <StatusBadge
              status={cb.state}
              forceTone={cbForceTone}
              className="px-3 py-1 text-xs font-semibold"
            />
          ) : (
            <span className="font-mono text-xs text-slate-400">—</span>
          )}
        </div>

        {/* Numeric KPI Strip */}
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <div className="rounded-xl border border-slate-200 bg-white p-3.5">
            <div className="text-xs text-slate-500">Failure Rate</div>
            <div
              className={`mt-1.5 font-mono text-xl font-semibold tabular-nums ${
                cb && cb.failureRate >= cb.failureRateThreshold
                  ? 'text-[#DC2626]'
                  : cb && cb.failureRate > 0
                    ? 'text-[#D97706]'
                    : 'text-[#059669]'
              }`}
            >
              {cb ? `${cb.failureRate.toFixed(1)}%` : '—'}
            </div>
          </div>

          <div className="rounded-xl border border-slate-200 bg-white p-3.5">
            <div className="text-xs text-slate-500">Buffered Calls</div>
            <div className="mt-1.5 font-mono text-xl font-semibold tabular-nums text-slate-900">
              {cb ? `${cb.bufferedCalls} / ${cb.slidingWindowSize}` : '—'}
            </div>
          </div>

          <div className="rounded-xl border border-slate-200 bg-white p-3.5">
            <div className="text-xs text-slate-500">Failed Calls</div>
            <div className="mt-1.5 font-mono text-xl font-semibold tabular-nums text-slate-900">
              {cb ? cb.failedCalls : '—'}
            </div>
          </div>

          <div className="rounded-xl border border-slate-200 bg-white p-3.5">
            <div className="text-xs text-slate-500">Fail-Fast (503)</div>
            <div
              className={`mt-1.5 font-mono text-xl font-semibold tabular-nums ${
                cb && cb.notPermittedCalls > 0 ? 'text-[#DC2626]' : 'text-slate-900'
              }`}
            >
              {cb ? cb.notPermittedCalls : '—'}
            </div>
          </div>
        </div>

        {/* Bulkhead Permits Bar */}
        <div className="space-y-2 rounded-xl border border-slate-200 bg-slate-50/70 px-4 py-3.5">
          <div className="flex items-center justify-between text-xs">
            <span className="font-medium text-slate-700">Bulkhead Concurrency Permits</span>
            <span className="font-mono font-semibold tabular-nums text-slate-900">
              {bh ? `${bh.availableConcurrentCalls} / ${bh.maxAllowedConcurrentCalls}` : '—'} available
            </span>
          </div>
          <div className="h-2 w-full overflow-hidden rounded-full bg-slate-200">
            <div
              className={`h-full rounded-full transition-[width] duration-150 ${
                usedPct >= 80
                  ? 'bg-[#DC2626]'
                  : usedPct >= 50
                    ? 'bg-[#D97706]'
                    : 'bg-[#2563EB]'
              }`}
              style={{ width: `${usedPct}%` }}
            />
          </div>
          <div className="flex items-center justify-between font-mono text-xs tabular-nums text-slate-500">
            <span>In-flight calls: {usedPermits}</span>
            <span>Sampled {status ? formatTimestamp(status.timestamp) : '—'}</span>
          </div>
        </div>
      </div>
    </section>
  );
}
