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
    return <span className="font-mono text-xs text-zinc-500">—</span>;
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
      className={`inline-flex max-w-full min-w-0 items-center gap-1.5 rounded border border-zinc-800 bg-zinc-900/90 px-2 py-0.5 font-mono text-xs text-zinc-200 ${className}`}
      title={value}
    >
      <span className="min-w-0 truncate select-all">{display}</span>
      <button
        type="button"
        onClick={() => void handleCopy()}
        aria-label={`Copy ${label}`}
        title={`Copy ${label}`}
        className="inline-flex h-4 w-4 shrink-0 items-center justify-center rounded text-zinc-500 transition-colors duration-150 hover:bg-zinc-800 hover:text-zinc-100 active:scale-[0.98]"
      >
        {copied ? (
          <Check className="h-3.5 w-3.5 text-emerald-400" strokeWidth={1.75} />
        ) : (
          <Copy className="h-3.5 w-3.5" strokeWidth={1.5} />
        )}
      </button>
    </span>
  );
}
