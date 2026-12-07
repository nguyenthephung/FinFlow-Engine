import { AlertTriangle, Clock, X, XCircle } from 'lucide-react';
import { useEffect, useState } from 'react';
import type { ProblemDetail } from '../../types/api';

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
  const isConflictOrWarning = httpStatus === 409 || httpStatus === 422;
  const containerClass = isConflictOrWarning
    ? 'border-amber-200 bg-[#FFFBEB] text-amber-900'
    : 'border-red-200 bg-[#FEF2F2] text-red-900';
  const iconColor = isConflictOrWarning ? 'text-[#D97706]' : 'text-[#DC2626]';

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
              <span className="rounded bg-white/80 px-1.5 py-0.5 font-mono text-xs font-medium tabular-nums ring-1 ring-current/15">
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
              <span className="inline-flex items-center gap-1 rounded-full border border-red-200 bg-white px-2 py-0.5 font-mono text-xs tabular-nums text-[#DC2626]">
                <Clock className="h-3 w-3" strokeWidth={1.75} />
                {countdown > 0 ? `Retry in ${countdown}s` : 'Ready to retry'}
              </span>
            )}
          </div>
          {problem.detail && <p className="text-xs leading-relaxed opacity-90 break-words">{problem.detail}</p>}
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
          className="rounded-md p-1 opacity-60 transition-colors duration-150 hover:bg-black/5 hover:opacity-100"
        >
          <X className="h-4 w-4" strokeWidth={1.75} />
        </button>
      )}
    </div>
  );
}
