import "server-only";

export type HealthStatus = "UP" | "DOWN" | "OUT_OF_SERVICE" | "UNKNOWN" | "UNREACHABLE";

export type ServiceHealth = {
  status: HealthStatus;
  components: Record<string, HealthStatus>;
  latencyMs: number | null;
};

type ActuatorHealth = {
  status?: string;
  components?: Record<string, { status?: string }>;
};

const KNOWN: ReadonlySet<string> = new Set(["UP", "DOWN", "OUT_OF_SERVICE", "UNKNOWN"]);
const toStatus = (s: string | undefined): HealthStatus =>
  s && KNOWN.has(s) ? (s as HealthStatus) : "UNKNOWN";

/** Calls Spring Boot `/actuator/health`. Never throws — an unreachable service is a status, not an error. */
export async function fetchServiceHealth(baseUrl: string, timeoutMs = 1500): Promise<ServiceHealth> {
  const started = performance.now();
  try {
    const res = await fetch(`${baseUrl}/actuator/health`, {
      cache: "no-store",
      signal: AbortSignal.timeout(timeoutMs),
      headers: { Accept: "application/json" },
    });
    // Actuator returns 503 with a JSON body when DOWN — still parse it.
    const body = (await res.json()) as ActuatorHealth;
    const components = Object.fromEntries(
      Object.entries(body.components ?? {}).map(([k, v]) => [k, toStatus(v.status)]),
    );
    return {
      status: toStatus(body.status),
      components,
      latencyMs: Math.round(performance.now() - started),
    };
  } catch {
    return { status: "UNREACHABLE", components: {}, latencyMs: null };
  }
}
