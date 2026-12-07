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
  emerald: 'bg-[#ECFDF5] text-[#059669] border-emerald-200',
  amber: 'bg-[#FFFBEB] text-[#D97706] border-amber-200',
  red: 'bg-[#FEF2F2] text-[#DC2626] border-red-200',
  slate: 'bg-slate-100 text-slate-700 border-slate-200',
  sky: 'bg-sky-50 text-sky-700 border-sky-200',
  violet: 'bg-violet-50 text-violet-700 border-violet-200',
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
      className={`inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-xs font-medium leading-tight ${TONE_CLASSES[tone]} ${className}`}
    >
      {icon}
      <span>{label ?? status}</span>
    </span>
  );
}
