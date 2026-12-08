import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  Eye,
  Loader2,
  MinusCircle,
  ShieldAlert,
  XCircle,
} from 'lucide-react';
import type { ReactNode } from 'react';

type Tone = 'emerald' | 'amber' | 'red' | 'slate' | 'sky' | 'violet';

interface StatusSpec {
  tone: Tone;
  icon: ReactNode;
}

const TONE_CLASSES: Record<Tone, string> = {
  emerald: 'bg-emerald-500/12 text-emerald-400 border-emerald-500/30',
  amber: 'bg-amber-500/12 text-amber-400 border-amber-500/30',
  red: 'bg-red-500/12 text-red-400 border-red-500/30',
  slate: 'bg-zinc-800/80 text-zinc-300 border-zinc-700/70',
  sky: 'bg-sky-500/12 text-sky-400 border-sky-500/30',
  violet: 'bg-zinc-800/80 text-violet-300 border-violet-500/30',
};

function resolveStatusSpec(raw: string): StatusSpec {
  const key = raw.toUpperCase();

  switch (key) {
    case 'SUCCESS':
    case 'POSTED':
    case 'VALID':
    case 'CLOSED':
    case 'UP':
    case 'CONNECTED':
    case 'ACTIVE':
    case 'APPROVED':
    case 'SENT':
    case 'COMPLETED':
    case 'NORMAL':
    case 'RESOLVED':
      return {
        tone: 'emerald',
        icon: <CheckCircle2 className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />,
      };

    case 'PENDING_VERIFY':
    case 'PENDING_APPROVAL':
    case 'HALF_OPEN':
    case 'HIGH_LATENCY':
    case 'TIMEOUT_AFTER_DEBIT':
    case 'RECONNECTING':
    case 'OPEN':
    case 'INVESTIGATING':
    case 'RETURNED':
    case 'IN_PROGRESS':
    case 'NEW':
      return {
        tone: 'amber',
        icon: <Clock className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />,
      };

    case 'FAILED':
    case 'REJECTED':
    case 'TAMPERED':
    case 'CORE_DOWN':
    case 'DISCONNECTED':
    case 'DOWN':
    case 'DLT':
    case 'FROZEN':
    case 'MISSING_IN_CORE':
    case 'MISSING_IN_PAYMENT':
    case 'AMOUNT_MISMATCH':
    case 'STATUS_MISMATCH':
      return {
        tone: 'red',
        icon: <XCircle className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />,
      };

    case 'PROCESSING':
      return {
        tone: 'sky',
        icon: <Loader2 className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />,
      };

    case 'MANUAL_REVIEW':
      return {
        tone: 'violet',
        icon: <Eye className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />,
      };

    case 'DRAFT':
    case 'INIT':
    case 'IDLE':
    default:
      return {
        tone: 'slate',
        icon: <MinusCircle className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />,
      };
  }
}

interface StatusBadgeProps {
  status: string;
  label?: string;
  forceTone?: Tone;
  className?: string;
}

export function StatusBadge({
  status,
  label,
  forceTone,
  className = '',
}: StatusBadgeProps) {
  const spec = resolveStatusSpec(status);
  const tone = forceTone ?? spec.tone;
  const icon =
    forceTone === 'red' ? (
      <ShieldAlert className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
    ) : forceTone === 'amber' ? (
      <AlertTriangle className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} />
    ) : (
      spec.icon
    );

  return (
    <span
      className={`inline-flex items-center gap-1 rounded border px-2 py-0.5 font-mono text-[11px] font-medium leading-tight ${TONE_CLASSES[tone]} ${className}`}
    >
      {icon}
      <span>{label ?? status}</span>
    </span>
  );
}
