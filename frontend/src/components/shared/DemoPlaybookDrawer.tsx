import { ArrowRight, BookOpen, CheckCircle2, X } from 'lucide-react';
import { useEffect, useState } from 'react';
import {
  DEMO_SCENARIOS,
  PLAYBOOK_CATEGORIES,
  type PlaybookCategory,
  type PlaybookScenario,
} from '../../lib/demoScenarios';

interface DemoPlaybookDrawerProps {
  open: boolean;
  activeScenarioId: string | null;
  onClose: () => void;
  onSelectScenario: (scenario: PlaybookScenario) => void;
}

export function DemoPlaybookDrawer({
  open,
  activeScenarioId,
  onClose,
  onSelectScenario,
}: DemoPlaybookDrawerProps) {
  const [selectedCategory, setSelectedCategory] = useState<PlaybookCategory | 'all'>('all');

  useEffect(() => {
    if (!open) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  const visibleScenarios =
    selectedCategory === 'all'
      ? DEMO_SCENARIOS
      : DEMO_SCENARIOS.filter((s) => s.category === selectedCategory);

  return (
    <div className="fixed inset-0 z-50 flex justify-end">
      {/* Backdrop */}
      <button
        type="button"
        aria-label="Close Demo Playbook"
        onClick={onClose}
        className="fixed inset-0 bg-black/65 backdrop-blur-xs transition-opacity duration-150"
      />

      {/* Drawer Panel */}
      <aside
        role="dialog"
        aria-modal="true"
        aria-label="Guided Demo Playbook"
        className="relative z-10 flex h-full w-full max-w-lg flex-col border-l border-zinc-800 bg-[#111115]"
      >
        <div className="flex items-center justify-between gap-3 border-b border-zinc-800 px-4 py-3.5 sm:px-6 sm:py-4">
          <div className="flex min-w-0 items-center gap-2.5">
            <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
              <BookOpen className="h-4 w-4" strokeWidth={1.75} />
            </div>
            <div className="min-w-0">
              <h2 className="truncate text-sm font-semibold text-zinc-100">
                Guided Demo Playbook ({DEMO_SCENARIOS.length} Scenarios)
              </h2>
              <p className="text-xs text-zinc-400">
                Pre-fills sample data and navigates to the right screen — you trigger every action
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Close playbook drawer"
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-zinc-400 transition-colors duration-150 hover:border-zinc-700 hover:text-zinc-100"
          >
            <X className="h-4 w-4" strokeWidth={1.75} />
          </button>
        </div>

        {/* Category Filter Strip */}
        <div className="flex flex-wrap items-center gap-1.5 border-b border-zinc-800 bg-[#111115] px-4 py-2.5 sm:px-6">
          {PLAYBOOK_CATEGORIES.map((cat) => {
            const count =
              cat.key === 'all'
                ? DEMO_SCENARIOS.length
                : DEMO_SCENARIOS.filter((s) => s.category === cat.key).length;
            const active = selectedCategory === cat.key;
            return (
              <button
                key={cat.key}
                type="button"
                onClick={() => setSelectedCategory(cat.key)}
                className={`inline-flex items-center gap-1 rounded border px-2.5 py-1 text-xs font-medium transition-colors duration-150 ${
                  active
                    ? 'border-emerald-500/40 bg-emerald-500/12 text-emerald-300'
                    : 'border-zinc-800 bg-zinc-900 text-zinc-400 hover:border-zinc-700 hover:text-zinc-100'
                }`}
              >
                <span>{cat.label}</span>
                <span className="font-mono text-[11px] tabular-nums opacity-75">({count})</span>
              </button>
            );
          })}
        </div>

        <div className="flex-1 space-y-4 overflow-y-auto bg-[#09090b] p-4 sm:p-6">
          {visibleScenarios.map((scenario) => {
            const Icon = scenario.icon;
            const isActive = activeScenarioId === scenario.id;

            return (
              <article
                key={scenario.id}
                className={`rounded-xl border bg-[#111115] p-4 transition-colors duration-150 ${
                  isActive ? 'border-emerald-500/50 ring-1 ring-emerald-500/20' : 'border-zinc-800/90'
                }`}
              >
                <div className="flex items-start justify-between gap-3">
                  <div className="flex items-start gap-2.5">
                    <div className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-zinc-800 bg-zinc-900 text-zinc-300">
                      <Icon className="h-4 w-4" strokeWidth={1.75} />
                    </div>
                    <div>
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-mono text-[11px] font-semibold text-emerald-400">
                          SCENARIO {scenario.number}
                        </span>
                        <span className="rounded border border-zinc-800 bg-zinc-900 px-1.5 py-0.5 font-mono text-[11px] text-zinc-400">
                          {scenario.businessRule}
                        </span>
                      </div>
                      <h3 className="mt-1 text-sm font-semibold text-zinc-100">
                        {scenario.title}
                      </h3>
                    </div>
                  </div>
                </div>

                <p className="mt-2 text-xs leading-relaxed text-zinc-400">{scenario.summary}</p>

                <ol className="mt-3 space-y-1.5 border-t border-zinc-800/80 pt-3 text-xs text-zinc-300">
                  {scenario.steps.map((step, index) => (
                    <li key={index} className="flex items-start gap-2">
                      <span className="mt-0.5 inline-flex h-4 w-4 shrink-0 items-center justify-center rounded-full border border-zinc-700 bg-zinc-900 font-mono text-[10px] font-semibold tabular-nums text-zinc-300">
                        {index + 1}
                      </span>
                      <span className="leading-relaxed">{step}</span>
                    </li>
                  ))}
                </ol>

                <div className="mt-3 flex items-start gap-2 rounded-lg border border-emerald-500/25 bg-emerald-500/10 px-3 py-2 text-xs text-emerald-200">
                  <CheckCircle2
                    className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-400"
                    strokeWidth={1.75}
                  />
                  <span>
                    <span className="font-medium">Expected:</span> {scenario.expectedOutcome}
                  </span>
                </div>

                <div className="mt-3 flex justify-end">
                  <button
                    type="button"
                    onClick={() => onSelectScenario(scenario)}
                    className="inline-flex h-9 w-full items-center justify-center gap-1.5 rounded-lg bg-emerald-500 px-3.5 text-xs font-semibold text-zinc-950 transition-colors duration-150 hover:bg-emerald-400 active:scale-[0.99] sm:h-8 sm:w-auto"
                  >
                    <span>{isActive ? 'Reload Scenario' : 'Load Scenario'}</span>
                    <ArrowRight className="h-3.5 w-3.5" strokeWidth={2} />
                  </button>
                </div>
              </article>
            );
          })}
        </div>
      </aside>
    </div>
  );
}
