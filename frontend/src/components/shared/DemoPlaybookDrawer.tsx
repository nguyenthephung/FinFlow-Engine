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
        className="fixed inset-0 bg-slate-900/30 transition-opacity duration-150"
      />

      {/* Drawer Panel */}
      <aside
        role="dialog"
        aria-modal="true"
        aria-label="Guided Demo Playbook"
        className="relative z-10 flex h-full w-full max-w-lg flex-col border-l border-slate-200 bg-white shadow-xl"
      >
        <div className="flex items-center justify-between gap-3 border-b border-slate-200 px-6 py-4">
          <div className="flex items-center gap-2.5">
            <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-blue-50 text-[#2563EB]">
              <BookOpen className="h-4 w-4" strokeWidth={1.75} />
            </div>
            <div>
              <h2 className="text-sm font-semibold text-slate-900">
                Guided Demo Playbook ({DEMO_SCENARIOS.length} Scenarios)
              </h2>
              <p className="text-xs text-slate-500">
                Pre-fills sample data and navigates to the right screen — you trigger every action
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Close playbook drawer"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-slate-200 bg-white text-slate-500 transition-colors duration-150 hover:bg-slate-50 hover:text-slate-900"
          >
            <X className="h-4 w-4" strokeWidth={1.75} />
          </button>
        </div>

        {/* Category Filter Strip */}
        <div className="flex flex-wrap items-center gap-1.5 border-b border-slate-200 bg-white px-6 py-2.5">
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
                className={`inline-flex items-center gap-1 rounded-md border px-2.5 py-1 text-xs font-medium transition-colors duration-150 ${
                  active
                    ? 'border-[#2563EB] bg-blue-50 text-[#2563EB]'
                    : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50 hover:text-slate-900'
                }`}
              >
                <span>{cat.label}</span>
                <span className="font-mono text-[11px] tabular-nums opacity-75">({count})</span>
              </button>
            );
          })}
        </div>

        <div className="flex-1 space-y-4 overflow-y-auto bg-[#F8FAFC] p-6">
          {visibleScenarios.map((scenario) => {
            const Icon = scenario.icon;
            const isActive = activeScenarioId === scenario.id;

            return (
              <article
                key={scenario.id}
                className={`rounded-xl border bg-white p-4 shadow-2xs transition-colors duration-150 ${
                  isActive ? 'border-[#2563EB] ring-1 ring-blue-100' : 'border-slate-200'
                }`}
              >
                <div className="flex items-start justify-between gap-3">
                  <div className="flex items-start gap-2.5">
                    <div className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-slate-100 text-slate-700">
                      <Icon className="h-4 w-4" strokeWidth={1.75} />
                    </div>
                    <div>
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-mono text-[11px] font-semibold text-[#2563EB]">
                          SCENARIO {scenario.number}
                        </span>
                        <span className="rounded bg-slate-100 px-1.5 py-0.5 font-mono text-[11px] text-slate-600">
                          {scenario.businessRule}
                        </span>
                      </div>
                      <h3 className="mt-1 text-sm font-semibold text-slate-900">
                        {scenario.title}
                      </h3>
                    </div>
                  </div>
                </div>

                <p className="mt-2 text-xs leading-relaxed text-slate-600">{scenario.summary}</p>

                <ol className="mt-3 space-y-1.5 border-t border-slate-100 pt-3 text-xs text-slate-700">
                  {scenario.steps.map((step, index) => (
                    <li key={index} className="flex items-start gap-2">
                      <span className="mt-0.5 inline-flex h-4 w-4 shrink-0 items-center justify-center rounded-full bg-slate-100 font-mono text-[10px] font-semibold tabular-nums text-slate-600">
                        {index + 1}
                      </span>
                      <span className="leading-relaxed">{step}</span>
                    </li>
                  ))}
                </ol>

                <div className="mt-3 flex items-start gap-2 rounded-lg border border-emerald-200 bg-[#ECFDF5] px-3 py-2 text-xs text-emerald-900">
                  <CheckCircle2
                    className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#059669]"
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
                    className="inline-flex h-8 items-center gap-1.5 rounded-lg bg-[#2563EB] px-3.5 text-xs font-medium text-white shadow-2xs transition-colors duration-150 hover:bg-blue-700 active:scale-[0.99]"
                  >
                    <span>{isActive ? 'Reload Scenario' : 'Load Scenario'}</span>
                    <ArrowRight className="h-3.5 w-3.5" strokeWidth={1.75} />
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
