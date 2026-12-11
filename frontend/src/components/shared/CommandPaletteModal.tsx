import {
  ArrowRightLeft,
  BookOpen,
  ChevronRight,
  Flame,
  ScanSearch,
  Search,
  ShieldCheck,
  UserCheck,
  X,
  Zap,
} from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';

export interface CommandPaletteAction {
  id: string;
  label: string;
  subtitle: string;
  icon: typeof ArrowRightLeft;
  onTrigger: () => void;
}

interface CommandPaletteModalProps {
  open: boolean;
  onClose: () => void;
  onNavigateTab: (tab: 'architecture' | 'transfer' | 'chaos' | 'xray' | 'audit') => void;
  onOpenPlaybook: () => void;
  onSwitchRole: (role: 'USER' | 'MAKER' | 'CHECKER') => void;
}

export function CommandPaletteModal({
  open,
  onClose,
  onNavigateTab,
  onOpenPlaybook,
  onSwitchRole,
}: CommandPaletteModalProps) {
  const [query, setQuery] = useState('');

  useEffect(() => {
    if (!open) {
      setQuery('');
      return;
    }
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [open, onClose]);

  const actions = useMemo<CommandPaletteAction[]>(
    () => [
      {
        id: 'new-transfer',
        label: 'Execute Internal Transfer',
        subtitle: 'Open synchronous TX1 / ESB / TX2 transfer console',
        icon: ArrowRightLeft,
        onTrigger: () => {
          onNavigateTab('transfer');
          onClose();
        },
      },
      {
        id: 'idempotency-storm',
        label: 'Idempotency & Maker-Checker Queue',
        subtitle: 'Test 5x duplicate storm or >50M dual-control approvals',
        icon: Zap,
        onTrigger: () => {
          onNavigateTab('transfer');
          onClose();
        },
      },
      {
        id: 'chaos-fault',
        label: 'Inject Core ESB Chaos Fault',
        subtitle: 'Simulate HIGH_LATENCY, TIMEOUT_AFTER_DEBIT, or CORE_DOWN',
        icon: Flame,
        onTrigger: () => {
          onNavigateTab('chaos');
          onClose();
        },
      },
      {
        id: 'inspect-xray',
        label: 'Inspect Transaction in X-Ray',
        subtitle: 'Correlate transferId across Payment, Core, Outbox, Notify & Audit',
        icon: ScanSearch,
        onTrigger: () => {
          onNavigateTab('xray');
          onClose();
        },
      },
      {
        id: 'verify-audit',
        label: 'Verify SHA-256 WORM Hash Chain & EOD',
        subtitle: 'Run cryptographic tamper check or T+0 reconciliation',
        icon: ShieldCheck,
        onTrigger: () => {
          onNavigateTab('audit');
          onClose();
        },
      },
      {
        id: 'demo-playbook',
        label: 'Open Guided Demo Playbook (5 Scenarios)',
        subtitle: 'Pre-fill curated scenarios with step-by-step verification',
        icon: BookOpen,
        onTrigger: () => {
          onClose();
          onOpenPlaybook();
        },
      },
      {
        id: 'role-checker',
        label: 'Switch Active Role to Checker (checker-01)',
        subtitle: 'Approve or reject >50M VND pending transfers (SoD enforced)',
        icon: UserCheck,
        onTrigger: () => {
          onSwitchRole('CHECKER');
          onClose();
        },
      },
    ],
    [onClose, onNavigateTab, onOpenPlaybook, onSwitchRole],
  );

  if (!open) return null;

  const q = query.trim().toLowerCase();
  const filtered = q
    ? actions.filter(
        (a) =>
          a.label.toLowerCase().includes(q) || a.subtitle.toLowerCase().includes(q),
      )
    : actions;

  return (
    <div className="fixed inset-0 z-50 flex items-start justify-center px-4 pt-[12vh]">
      <button
        type="button"
        aria-label="Close command palette"
        onClick={onClose}
        className="fixed inset-0 bg-black/65 backdrop-blur-xs"
      />

      <div
        role="dialog"
        aria-modal="true"
        aria-label="Create or jump to FinFlow action"
        className="relative z-10 w-full max-w-md overflow-hidden rounded-xl border border-[#2f2b42] bg-[#181622] shadow-2xl"
      >
        <div className="px-3.5 pt-2.5 text-[11px] font-medium text-zinc-500">
          Create &gt;
        </div>
        <div className="flex items-center gap-2.5 border-b border-[#2b283b] px-3.5 py-2.5">
          <Search className="h-4 w-4 shrink-0 text-violet-400" strokeWidth={1.75} />
          <input
            type="text"
            autoFocus
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="What do you need?"
            className="w-full bg-transparent text-sm text-zinc-100 placeholder:text-zinc-500 focus:outline-none"
          />
          <button
            type="button"
            onClick={onClose}
            aria-label="Close modal"
            className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded text-zinc-400 hover:bg-[#2a273b] hover:text-zinc-100"
          >
            <X className="h-3.5 w-3.5" strokeWidth={1.75} />
          </button>
        </div>

        <div className="max-h-80 divide-y divide-white/[0.04] overflow-y-auto p-1.5">
          {filtered.length === 0 ? (
            <div className="px-3 py-6 text-center text-xs text-zinc-500">
              No matching command found.
            </div>
          ) : (
            filtered.map((item) => {
              const Icon = item.icon;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={item.onTrigger}
                  className="group flex w-full items-center justify-between gap-3 rounded-lg px-3 py-2.5 text-left transition-colors duration-150 hover:bg-[#232032]"
                >
                  <div className="flex min-w-0 items-center gap-2.5">
                    <Icon className="h-4 w-4 shrink-0 text-zinc-400 group-hover:text-violet-300" strokeWidth={1.75} />
                    <div className="min-w-0">
                      <div className="truncate text-xs font-medium text-zinc-100">
                        {item.label}
                      </div>
                      <div className="truncate text-[11px] text-zinc-500">{item.subtitle}</div>
                    </div>
                  </div>
                  <ChevronRight className="h-3.5 w-3.5 shrink-0 text-zinc-600 group-hover:text-zinc-300" strokeWidth={1.75} />
                </button>
              );
            })
          )}
        </div>
      </div>
    </div>
  );
}
