# FinFlow Engine

**High-reliability banking transfer & chaos playground.**
A simulated internal bank-transfer system engineered for **zero money loss** and **zero duplicate debit**, with a
Chaos Playground UI to inject faults (timeout after debit, core down, duplicate request storms) and watch the system
self-heal in real time.

> Status: **Phase 0 — scaffolding & infrastructure complete.** See [roadmap](#roadmap).

## Architecture at a glance

```mermaid
flowchart LR
  UI["Next.js Command Center :3000"] -->|REST + STOMP| PAY["payment-service :8081"]
  PAY -->|"HTTP · CircuitBreaker · Bulkhead"| CORE["mock-core-esb :8082"]
  PAY -->|"Transactional Outbox"| K{{"Kafka (KRaft)"}}
  K --> NOTI["notification-service :8083"]
  K --> AUD["audit-service :8084"]
  AUD -->|"SHA-256 hash chain"| S3[("MinIO WORM")]
```

- **Synchronous plane** — idempotency keys, split short transactions (TX1 / remote call / TX2), Resilience4j,
  `PENDING_VERIFY` + reconciler (`FOR UPDATE SKIP LOCKED`), maker-checker for large transfers.
- **Asynchronous plane** — transactional outbox → Kafka → notifications (WebSocket + inbox), WORM audit hash chain,
  end-of-day reconciliation (Spring Batch).

Full design: [`docs/SYSTEM_DESIGN.md`](docs/SYSTEM_DESIGN.md) · Spec: [`docs/specs/00-master-blueprint.md`](docs/specs/00-master-blueprint.md)

## Tech stack

| Layer | Technology |
|---|---|
| Backend | Java 21 (virtual threads), Spring Boot 4.2, Spring MVC, Data JPA, Flyway, Spring Batch |
| Resilience / locking | Resilience4j, Redisson |
| Data | PostgreSQL 16 (database per service), Redis 7 |
| Messaging | Apache Kafka 3.8 (KRaft) + Kafka UI |
| Audit | MinIO (S3) bucket with object lock (WORM) |
| Frontend | Next.js 16 (App Router), React 19, TypeScript, Tailwind CSS v4, shadcn/ui |
| Observability / test | Micrometer, Prometheus, Grafana, OpenTelemetry, Testcontainers, k6 |

Version rationale: [ADR-0001](docs/adr/0001-platform-versions.md).

## Repository layout

```text
.agent/            AI rules (3) and skills (4) for coding agents — see AGENTS.md
docs/              SYSTEM_DESIGN, ADRs, specs, AI collaboration log
infra/             docker-compose, Postgres init, Prometheus, Grafana provisioning
services/          Maven multi-module: payment-service, mock-core-esb, notification-service, audit-service
frontend/          Next.js Fintech Command Center
k6-tests/          load & idempotency stress tests
```

## Getting started

### Prerequisites
- Docker Desktop (≥ 6 GB RAM allocated)
- JDK 21 (`/usr/libexec/java_home -v 21` must resolve on macOS, or set `JAVA_HOME`)
- Node.js ≥ 20.9 and npm

### 1. Infrastructure
```bash
make infra-up        # = cp .env.example .env (if missing) + docker compose up -d
make infra-ps        # all long-running containers healthy; kafka-init & minio-init "Exited (0)"
```

### 2. Backend services
```bash
make build           # compile + Testcontainers integration tests for all 4 services
make run-payment     # in separate terminals: run-core, run-notification, run-audit
make health          # 200 from every /actuator/health
```

### 3. Frontend
```bash
make fe-install
make fe-dev          # http://localhost:3000 — shows live health of all services
```

## Local endpoints

| What | URL | Credentials (dev) |
|---|---|---|
| Command Center (Next.js) | http://localhost:3000 | — |
| payment-service | http://localhost:8081/actuator/health | — |
| mock-core-esb | http://localhost:8082/actuator/health | — |
| notification-service | http://localhost:8083/actuator/health | — |
| audit-service | http://localhost:8084/actuator/health | — |
| Kafka UI | http://localhost:8090 | — |
| MinIO console | http://localhost:9001 | `finflow` / `finflow_minio_pw` |
| Prometheus | http://localhost:9090/targets | — |
| Grafana | http://localhost:3001 | `admin` / `admin` |
| PostgreSQL | `localhost:5432` | `payment_svc/payment_pw`, `core_svc/core_pw`, … (see `.env.example`) |

## Roadmap

| Phase | Scope | Status |
|---|---|---|
| 0 | Monorepo, AI rules/skills, Docker infra, service skeletons, Next.js shell | ✅ Done |
| 1 | Sync plane: idempotency, TX1/TX2, Resilience4j, Mock Core ledger + chaos API | ⏳ |
| 2 | Reconciler (`SKIP LOCKED`) & Maker-Checker | ⏳ |
| 3 | Outbox relay, Kafka, notification, WORM audit, EOD batch | ⏳ |
| 4 | Fintech Command Center UI (Transfer studio, Chaos panel, X-Ray, Audit) | ⏳ |
| 5 | Testcontainers suites, k6 load tests, Grafana evidence, demo video | ⏳ |

## Engineering principles
The eight non-negotiable rules (core is source of truth, short transactions, timeout ≠ failed, idempotency everywhere,
`BigDecimal` + ULID, transactional outbox, PII masking, state-machine integrity) are in
[`.agent/rules/01-architecture-principles.md`](.agent/rules/01-architecture-principles.md).

## AI-assisted development
This project is built with AI coding agents under explicit rules and skills; every significant contribution and human
decision is recorded in [`docs/AI_COLLABORATION_LOG.md`](docs/AI_COLLABORATION_LOG.md).
