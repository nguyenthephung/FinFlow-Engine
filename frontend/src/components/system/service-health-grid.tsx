import { connection } from "next/server";
import { Activity, CircleAlert, CircleCheck, CircleOff } from "lucide-react";

import { Badge } from "@/components/ui/badge";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { fetchServiceHealth, type HealthStatus } from "@/lib/api/health";
import { backendServices } from "@/lib/config";
import { cn } from "@/lib/utils";

const statusStyle: Record<HealthStatus, { label: string; className: string; Icon: typeof CircleCheck }> = {
  UP: { label: "UP", className: "border-emerald-500/40 bg-emerald-500/10 text-emerald-400", Icon: CircleCheck },
  DOWN: { label: "DOWN", className: "border-red-500/40 bg-red-500/10 text-red-400", Icon: CircleAlert },
  OUT_OF_SERVICE: { label: "OUT OF SERVICE", className: "border-amber-500/40 bg-amber-500/10 text-amber-400", Icon: CircleAlert },
  UNKNOWN: { label: "UNKNOWN", className: "border-zinc-500/40 bg-zinc-500/10 text-zinc-400", Icon: Activity },
  UNREACHABLE: { label: "OFFLINE", className: "border-zinc-600/40 bg-zinc-800/40 text-zinc-500", Icon: CircleOff },
};

/** Live health of the 4 Spring Boot services. Rendered per request (streamed inside <Suspense>). */
export async function ServiceHealthGrid() {
  await connection(); // opt into request-time rendering: health must never be cached
  const results = await Promise.all(
    backendServices.map(async (svc) => ({ svc, health: await fetchServiceHealth(svc.baseUrl) })),
  );

  return (
    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      {results.map(({ svc, health }) => {
        const s = statusStyle[health.status];
        return (
          <Card key={svc.id} className="border-white/10 bg-zinc-900/60">
            <CardHeader>
              <div className="flex items-center justify-between gap-2">
                <CardTitle className="font-mono text-sm">{svc.name}</CardTitle>
                <Badge variant="outline" className={cn("gap-1 font-mono", s.className)}>
                  <s.Icon className="size-3" aria-hidden />
                  {s.label}
                </Badge>
              </div>
              <CardDescription>{svc.role}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-2 text-xs text-zinc-400">
              <div className="flex justify-between font-mono">
                <span>:{svc.port}</span>
                <span>{health.latencyMs !== null ? `${health.latencyMs} ms` : "—"}</span>
              </div>
              {Object.keys(health.components).length > 0 && (
                <ul className="flex flex-wrap gap-1.5">
                  {Object.entries(health.components).map(([name, status]) => (
                    <li
                      key={name}
                      className={cn(
                        "rounded border px-1.5 py-0.5 font-mono text-[10px]",
                        statusStyle[status].className,
                      )}
                    >
                      {name}
                    </li>
                  ))}
                </ul>
              )}
            </CardContent>
          </Card>
        );
      })}
    </div>
  );
}

export function ServiceHealthGridSkeleton() {
  return (
    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      {backendServices.map((svc) => (
        <Card key={svc.id} className="h-36 animate-pulse border-white/10 bg-zinc-900/40" />
      ))}
    </div>
  );
}
