import { Suspense } from "react";
import { ArrowUpRight } from "lucide-react";

import { ServiceHealthGrid, ServiceHealthGridSkeleton } from "@/components/system/service-health-grid";
import { Separator } from "@/components/ui/separator";
import { infraConsoles } from "@/lib/config";

const roadmap = [
  { phase: "0", title: "Scaffolding & infrastructure", done: true },
  { phase: "1", title: "Sync plane & Mock Core chaos", done: false },
  { phase: "2", title: "Reconciler (SKIP LOCKED) & Maker-Checker", done: false },
  { phase: "3", title: "Outbox · Kafka · Notification · Audit · EOD", done: false },
  { phase: "4", title: "Fintech Command Center UI", done: false },
  { phase: "5", title: "Verification, load testing & showcase", done: false },
];

export default function HomePage() {
  return (
    <main className="mx-auto w-full max-w-7xl flex-1 space-y-10 px-6 py-10">
      <header className="space-y-2">
        <p className="font-mono text-xs uppercase tracking-[0.2em] text-emerald-400">FinFlow Engine</p>
        <h1 className="text-3xl font-semibold tracking-tight text-zinc-50">Fintech Command Center</h1>
        <p className="max-w-2xl text-sm text-zinc-400">
          High-reliability banking transfer &amp; chaos playground. Zero money loss, zero duplicate debit.
        </p>
      </header>

      <section aria-labelledby="services-heading" className="space-y-4">
        <h2 id="services-heading" className="text-sm font-medium text-zinc-300">
          Backend services
        </h2>
        <Suspense fallback={<ServiceHealthGridSkeleton />}>
          <ServiceHealthGrid />
        </Suspense>
      </section>

      <Separator className="bg-white/10" />

      <div className="grid gap-10 lg:grid-cols-2">
        <section aria-labelledby="infra-heading" className="space-y-4">
          <h2 id="infra-heading" className="text-sm font-medium text-zinc-300">
            Infrastructure consoles
          </h2>
          <ul className="grid gap-3 sm:grid-cols-2">
            {infraConsoles.map((c) => (
              <li key={c.name}>
                <a
                  href={c.url}
                  target="_blank"
                  rel="noreferrer"
                  className="group flex items-center justify-between rounded-lg border border-white/10 bg-zinc-900/60 px-4 py-3 transition-colors hover:border-emerald-500/40 focus-visible:outline-2 focus-visible:outline-emerald-500"
                >
                  <span>
                    <span className="block text-sm text-zinc-100">{c.name}</span>
                    <span className="block font-mono text-xs text-zinc-500">{c.hint}</span>
                  </span>
                  <ArrowUpRight className="size-4 text-zinc-500 group-hover:text-emerald-400" aria-hidden />
                </a>
              </li>
            ))}
          </ul>
        </section>

        <section aria-labelledby="roadmap-heading" className="space-y-4">
          <h2 id="roadmap-heading" className="text-sm font-medium text-zinc-300">
            Roadmap
          </h2>
          <ol className="space-y-2">
            {roadmap.map((r) => (
              <li key={r.phase} className="flex items-center gap-3 text-sm">
                <span
                  className={
                    r.done
                      ? "grid size-6 place-items-center rounded-full bg-emerald-500/15 font-mono text-xs text-emerald-400"
                      : "grid size-6 place-items-center rounded-full bg-zinc-800 font-mono text-xs text-zinc-500"
                  }
                >
                  {r.phase}
                </span>
                <span className={r.done ? "text-zinc-100" : "text-zinc-500"}>{r.title}</span>
                {r.done && <span className="sr-only">(done)</span>}
              </li>
            ))}
          </ol>
        </section>
      </div>
    </main>
  );
}
