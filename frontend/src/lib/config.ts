import "server-only";

/**
 * Backend service registry. URLs are read on the server only (never exposed to the browser).
 * Override via env — see frontend/.env.example.
 */
export type BackendService = {
  id: "payment" | "core" | "notification" | "audit";
  name: string;
  port: number;
  baseUrl: string;
  role: string;
};

export const backendServices: BackendService[] = [
  {
    id: "payment",
    name: "payment-service",
    port: 8081,
    baseUrl: process.env.PAYMENT_SERVICE_URL ?? "http://localhost:8081",
    role: "Sync plane · idempotency · reconciler · outbox",
  },
  {
    id: "core",
    name: "mock-core-esb",
    port: 8082,
    baseUrl: process.env.CORE_ESB_URL ?? "http://localhost:8082",
    role: "ACID ledger · chaos control",
  },
  {
    id: "notification",
    name: "notification-service",
    port: 8083,
    baseUrl: process.env.NOTIFICATION_SERVICE_URL ?? "http://localhost:8083",
    role: "Kafka consumers · WebSocket · inbox",
  },
  {
    id: "audit",
    name: "audit-service",
    port: 8084,
    baseUrl: process.env.AUDIT_SERVICE_URL ?? "http://localhost:8084",
    role: "SHA-256 hash chain · WORM · verifier",
  },
];

export const infraConsoles = [
  { name: "Kafka UI", url: "http://localhost:8090", hint: "topics · lag · DLT" },
  { name: "MinIO Console", url: "http://localhost:9001", hint: "finflow-audit-worm" },
  { name: "Prometheus", url: "http://localhost:9090/targets", hint: "scrape targets" },
  { name: "Grafana", url: "http://localhost:3001", hint: "FinFlow dashboards" },
] as const;
