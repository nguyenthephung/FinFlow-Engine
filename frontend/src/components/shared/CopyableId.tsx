import { Check, Copy } from 'lucide-react';
import { useState } from 'react';
import { middleTruncate } from '../../lib/format';

interface CopyableIdProps {
  value: string | null | undefined;
  label?: string;
  head?: number;
  tail?: number;
  full?: boolean;
  className?: string;
}

export function CopyableId({
  value,
  label = 'identifier',
  head = 6,
  tail = 4,
  full = false,
  className = '',
}: CopyableIdProps) {
  const [copied, setCopied] = useState(false);

  if (!value) {
    return <span className="font-mono text-xs text-slate-400">—</span>;
  }

  const display = full ? value : middleTruncate(value, head, tail);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // Clipboard API unavailable in non-secure context
    }
  };

  return (
    <span
      className={`inline-flex items-center gap-1.5 rounded-md border border-slate-200 bg-slate-50 px-2 py-0.5 font-mono text-xs text-slate-700 ${className}`}
      title={value}
    >
      <span className="select-all">{display}</span>
      <button
        type="button"
        onClick={() => void handleCopy()}
        aria-label={`Copy ${label}`}
        title={`Copy ${label}`}
        className="inline-flex h-4 w-4 shrink-0 items-center justify-center rounded text-slate-400 transition-colors duration-150 hover:bg-slate-200/70 hover:text-slate-700 active:scale-[0.98]"
      >
        {copied ? (
          <Check className="h-3.5 w-3.5 text-emerald-600" strokeWidth={1.75} />
        ) : (
          <Copy className="h-3.5 w-3.5" strokeWidth={1.5} />
        )}
      </button>
    </span>
  );
}
