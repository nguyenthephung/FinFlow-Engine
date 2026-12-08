import { AlertTriangle, Clock, Info, X, XCircle } from 'lucide-react';
import { useEffect, useState } from 'react';
import type { ProblemDetail } from '../../types/api';

function getBusinessGuidance(httpStatus: number | undefined, code: string | undefined): string | null {
  const normalizedCode = code?.toUpperCase() ?? '';

  if (httpStatus === 409 || normalizedCode === 'IDEMPOTENCY_IN_PROGRESS') {
    return 'Another request with this Idempotency-Key is still in flight. Wait briefly and retry with the same key to receive the cached result without double-debiting.';
  }
  if (normalizedCode === 'APPROVAL_REQUIRED') {
    return 'Transfers above 50,000,000 VND are blocked from direct settlement and must pass through 4-eyes Maker-Checker review in the Approval Queue.';
  }
  if (normalizedCode === 'IDEMPOTENCY_KEY_REUSED') {
    return 'This Idempotency-Key is already bound to a different transfer payload. Click New Key to start a separate payment intent.';
  }
  if (normalizedCode === 'ACCOUNT_FROZEN') {
    return 'Core Banking blocked this transfer because one of the accounts is FROZEN. Zero funds were moved.';
  }
  if (normalizedCode === 'INSUFFICIENT_FUNDS') {
    return 'Core Banking atomic conditional debit (WHERE balance >= amount) rejected the transfer to prevent an overdraft.';
  }
  if (normalizedCode === 'SAME_ACCOUNT' || normalizedCode === 'INVALID_TRANSFER') {
    return 'Rejected by payment-service input validation (e.g. source and destination accounts must differ) before calling Core Banking.';
  }
  if (httpStatus === 403 || normalizedCode === 'MAKER_CHECKER_SAME_USER') {
    return 'Segregation of Duties enforced server-side: the Maker cannot approve their own transfer. Switch the top role selector to Checker (checker-01).';
  }
  if (
    httpStatus === 503 ||
    normalizedCode === 'CORE_CIRCUIT_OPEN' ||
    normalizedCode === 'CORE_BULKHEAD_FULL' ||
    normalizedCode === 'CORE_SYSTEM_UNAVAILABLE'
  ) {
    return 'Rejected fail-fast before reaching Core Banking — zero debit occurred. Safe to retry with the same Idempotency-Key once Retry-After elapses.';
  }
  if (httpStatus === 422) {
    return 'Request failed business validation prior to Core ledger debit. Review the details above before retrying.';
  }
  return null;
}

interface ProblemBannerProps {
  problem: ProblemDetail | null;
  status?: number;
  retryAfterSeconds?: number | null;
  onDismiss?: () => void;
  className?: string;
}

export function ProblemBanner({
  problem,
  status,
  retryAfterSeconds,
  onDismiss,
  className = '',
}: ProblemBannerProps) {
  const [countdown, setCountdown] = useState<number>(retryAfterSeconds ?? 0);

  useEffect(() => {
    setCountdown(retryAfterSeconds ?? 0);
  }, [retryAfterSeconds, problem]);

  useEffect(() => {
    if (countdown <= 0) return;
    const timer = window.setInterval(() => {
      setCountdown((prev) => (prev > 0 ? prev - 1 : 0));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [countdown]);

  if (!problem) return null;

  const httpStatus = status ?? problem.status;
  const businessGuidance = getBusinessGuidance(httpStatus, problem.code);
  const isConflictOrWarning = httpStatus === 409 || httpStatus === 422;
  const containerClass = isConflictOrWarning
    ? 'border-amber-500/30 bg-amber-950/35 text-amber-200'
    : 'border-red-500/30 bg-red-950/35 text-red-200';
  const iconColor = isConflictOrWarning ? 'text-amber-400' : 'text-red-400';

  return (
    <div
      role="alert"
      className={`flex items-start justify-between gap-3 rounded-lg border px-4 py-3 text-sm ${containerClass} ${className}`}
    >
      <div className="flex min-w-0 items-start gap-2.5">
        {isConflictOrWarning ? (
          <AlertTriangle className={`mt-0.5 h-4 w-4 shrink-0 ${iconColor}`} strokeWidth={1.75} />
        ) : (
          <XCircle className={`mt-0.5 h-4 w-4 shrink-0 ${iconColor}`} strokeWidth={1.75} />
        )}
        <div className="min-w-0 space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            {httpStatus !== undefined && httpStatus > 0 && (
              <span className="rounded border border-white/15 bg-zinc-950/70 px-1.5 py-0.5 font-mono text-xs font-medium tabular-nums">
                HTTP {httpStatus}
              </span>
            )}
            {problem.code && (
              <span className="font-mono text-xs font-semibold">{problem.code}</span>
            )}
            {!problem.code && problem.title && (
              <span className="font-medium">{problem.title}</span>
            )}
            {retryAfterSeconds !== null && retryAfterSeconds !== undefined && (
              <span className="inline-flex items-center gap-1 rounded border border-red-500/30 bg-zinc-950/80 px-2 py-0.5 font-mono text-xs tabular-nums text-red-300">
                <Clock className="h-3 w-3" strokeWidth={1.75} />
                {countdown > 0 ? `Retry in ${countdown}s` : 'Ready to retry'}
              </span>
            )}
          </div>
          {problem.detail && <p className="text-xs leading-relaxed opacity-90 break-words">{problem.detail}</p>}
          {businessGuidance && (
            <p className="mt-1 flex items-start gap-1.5 rounded border border-zinc-800 bg-zinc-950/75 px-2.5 py-1.5 text-xs leading-relaxed text-zinc-300">
              <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-zinc-400" strokeWidth={1.75} />
              <span>{businessGuidance}</span>
            </p>
          )}
          {problem.errors && Object.keys(problem.errors).length > 0 && (
            <ul className="mt-1 space-y-0.5 font-mono text-xs opacity-85">
              {Object.entries(problem.errors).map(([field, msg]) => (
                <li key={field}>
                  {field}: {msg}
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>

      {onDismiss && (
        <button
          type="button"
          onClick={onDismiss}
          aria-label="Dismiss alert"
          className="rounded p-1 opacity-60 transition-colors duration-150 hover:bg-white/10 hover:opacity-100"
        >
          <X className="h-4 w-4" strokeWidth={1.75} />
        </button>
      )}
    </div>
  );
}
