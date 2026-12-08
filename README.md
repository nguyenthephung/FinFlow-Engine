# FinFlow Engine

**Production-grade internal bank-transfer simulator & chaos-engineering platform** engineered around two non-negotiable financial invariants: **zero money loss** and **zero duplicate debit**.

Built with **Java 21 · Spring Boot 4.2 · PostgreSQL 16 · Redis 7 · Apache Kafka (KRaft) · MinIO (WORM) · React 19 / Vite · Testcontainers · k6**.

[![CI](https://img.shields.io/badge/CI-GitHub%20Actions-2088FF?logo=githubactions&logoColor=white)](.github/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)](services/pom.xml)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot&logoColor=white)](services/pom.xml)
[![Tests](https://img.shields.io/badge/Verified-120%20Tests%20(76%20Unit%20%2B%2044%20IT)-059669)](services/)
[![Load & Chaos](https://img.shields.io/badge/Verification-Testcontainers%20%2B%20k6-2496ED?logo=docker&logoColor=white)](load-tests/)

---

## Executive Overview (30-Second Summary)

Real-world core banking systems face brutal failure modes: customers double-click transfers on flaky networks, downstream Core Banking systems time out *after* debiting an account, high-value treasury transfers require dual human approval, and regulators demand tamper-evident audit logs.

**FinFlow Engine** demonstrates how modern banking backends solve these problems end-to-end — complete with an interactive **Treasury Operations Console** featuring a built-in **Guided Demo Playbook** (**10 filterable one-click scenarios**) so reviewers can test every banking invariant and edge case live in minutes.

### Real Banking Problems → Engineered Solutions

| Real-World Banking Problem | Business Rule Enforced | Technical Mechanism |
|---|---|---|
| **Double-click or network retry** sends the same transfer multiple times | **Zero Duplicate Debit** | Layered idempotency: `payment-service` PK `(user_id, idem_key)` + SHA-256 `request_hash` (`200 Replayed` on cache hit, `409` in-flight, `422` payload mismatch) + `mock-core-esb` `UNIQUE(external_ref)` |
| **Core Banking times out after debiting** the customer's account | **Timeout ≠ Failed** | Split short transactions (`TX1` / `TX2`); timeout records `202 PENDING_VERIFY` (never false `FAILED`) and a `FOR UPDATE SKIP LOCKED` Reconciler resolves truth via idempotent Core inquiry |
| **High-value corporate transfer (> 50M VND)** poses fraud/operational risk | **4-Eyes Segregation of Duties** | Direct transfers `> 50,000,000 VND` blocked with `422 APPROVAL_REQUIRED`; Maker-Checker state machine enforces `checker_id != maker_id` server-side (`403 MAKER_CHECKER_SAME_USER`) |
| **Core Banking outage or latency spike** cascades and exhausts DB connections | **Pool Isolation & Fail-Fast** | Outbound HTTP calls run strictly outside `@Transactional`; Resilience4j Bulkhead + Circuit Breaker trip `OPEN` and return instant `503 + Retry-After` with zero Core debit |
| **Audit log tampering or end-of-day ledger drift** violates compliance | **Tamper-Evident WORM & T+0 Recon** | Transactional Outbox → Kafka → SHA-256 hash-chained snapshots written once to MinIO WORM Object Lock + automated EOD T+0 cross-ledger reconciliation |

---

## Two-Plane Architecture

FinFlow separates the **Synchronous Money Plane** (fast, idempotent, short DB transactions) from the **Asynchronous Event Plane** (notifications, tamper-evident WORM audit, EOD reconciliation). Nothing in the async plane ever moves money.

```mermaid
flowchart TB
    UI["Treasury Operations Console<br/>React 19 + Vite (:3000)<br/>Guided Demo Playbook · X-Ray · Chaos"]

    subgraph SYNC["Synchronous Plane (Path of Money)"]
        direction LR
        PAY["payment-service (:8081)<br/>Idempotency · TX1/TX2 · Maker-Checker<br/>Reconciler (SKIP LOCKED)"]
        REDIS[("Redis 7<br/>Redisson Locks")]
        PG_PAY[("PostgreSQL 16<br/>payment_db + outbox_event")]
        CORE["mock-core-esb (:8082)<br/>Source of Truth · Chaos Engine"]
        PG_CORE[("PostgreSQL 16<br/>core_db (Ledger)")]

        PAY <-->|"Contention Lock"| REDIS
        PAY <-->|"TX1 / TX2"| PG_PAY
        PAY -->|"HTTP · CircuitBreaker · Bulkhead<br/>(Outside @Transactional)"| CORE
        CORE <-->|"Ordered Lock + Conditional Debit"| PG_CORE
    end

    subgraph ASYNC["Asynchronous Plane (Events & Compliance)"]
        direction LR
        KAFKA{{"Apache Kafka (KRaft)<br/>transfer.events · audit.events"}}
        NOTI["notification-service (:8083)<br/>STOMP WebSocket · Inbox"]
        PG_NOTI[("PostgreSQL 16<br/>notification_db")]
        AUD["audit-service (:8084)<br/>SHA-256 Hash Chain"]
        PG_AUD[("PostgreSQL 16<br/>audit_db")]
        MINIO[("MinIO S3<br/>WORM Object Lock")]

        KAFKA --> NOTI
        NOTI <--> PG_NOTI
        KAFKA --> AUD
        AUD <--> PG_AUD
        AUD -->|"Immutable Snapshots"| MINIO
    end

    UI -->|"REST + Idempotency-Key + traceparent"| PAY
    UI -.->|"Chaos Fault Controls"| CORE
    NOTI -.->|"Live STOMP Push"| UI
    PG_PAY -->|"Transactional Outbox Relay"| KAFKA
```

---

## Quick Start & Interactive Guided Demo (3 Steps)

**Prerequisites:** Docker Desktop (≥ 6 GB RAM), JDK 21, Node.js 20+, and [`k6`](https://k6.io/) (`brew install k6`).

```bash
# 1. Boot infrastructure (Postgres, Redis, Kafka, MinIO, Prometheus, Grafana) + all 4 Spring Boot services
make demo-up

# 2. Launch the Treasury Operations Console (http://localhost:3000) in a second terminal
make run-frontend

# 3. (Optional) Run the full k6 Load, Idempotency Storm & Chaos Resilience suite
make load-test
```

### Explore in 5 Minutes Using the Built-In Demo Playbook (10 Scenarios)
1. Open **http://localhost:3000**.
2. Click **`Demo Playbook`** in the top-right header and filter by **Validation & Idempotency (5)**, **4-Eyes Approval (1)**, **Chaos & Recovery (3)**, or **Audit & EOD (1)**:
   - **01 — Double-Submit & Idempotency Storm:** `Fire 5x Duplicate Requests` + **Before/After Balance Delta** proving exactly 1 Core debit, plus sequential `200 Replayed`.
   - **02 — Idempotency Key Reuse / Payload Tampering:** Same key + changed amount → `422 IDEMPOTENCY_KEY_REUSED` (SHA-256 `request_hash` guard).
   - **03 — Frozen Account Compliance Block:** Debit from seeded `****0099` (`FROZEN`) → `422 ACCOUNT_FROZEN`.
   - **04 — Insufficient Funds Conditional Debit:** Overdraft guard via atomic `WHERE balance >= :amt` → `422 INSUFFICIENT_FUNDS`.
   - **05 — Same-Account Self-Transfer Guard:** `****0001 → ****0001` rejected at Payment Service input validation.
   - **06 — High-Value 4-Eyes Approval (> 50M VND):** `422 APPROVAL_REQUIRED`, `403 MAKER_CHECKER_SAME_USER`, Return/Edit/Resubmit, and Checker settlement.
   - **07 — High Latency & HikariCP Pool Isolation:** `HIGH_LATENCY (1500 ms)` proves `TX1`/`TX2` never starve DB connections.
   - **08 — Timeout After Debit & Reconciler Recovery:** `TIMEOUT_AFTER_DEBIT (5000 ms)` → amber `202 PENDING_VERIFY` → Reconciler → 6-stage **Transaction X-Ray**.
   - **09 — Core Outage & Circuit Breaker Fail-Fast:** `CORE_DOWN` → Resilience4j `OPEN` → instant `503 + Retry-After`.
   - **10 — Audit WORM Integrity & EOD Reconciliation:** `POST /api/v1/audit/verify` (`CHAIN VALID`) + T+0 EOD reconciliation.

> For a detailed Vietnamese interview walkthrough script (including talking points and common technical Q&A), see [`docs/DEMO_GUIDE.md`](docs/DEMO_GUIDE.md).

When finished, tear down with `make demo-down && make infra-down` (or run `make build` for the full offline Testcontainers verification suite).

---

## 8 Fintech Invariants & Automated Verification

Every architectural rule in [`.agent/rules/01-architecture-principles.md`](.agent/rules/01-architecture-principles.md) is verified by **120 automated tests** (`76` unit + `44` Testcontainers integration tests via `cd services && ./mvnw -B verify`) and **3 k6 stress/chaos scripts**:

| # | Fintech Invariant | Mechanism | Verified By (Test Harness) |
|---|---|---|---|
| **1** | **Core is Source of Truth** | Conditional SQL debit (`balance >= :amt`) + ascending `account_no` row locking to prevent deadlocks; Redis locks only reduce contention. | [`CoreTransferIT`](services/mock-core-esb/src/test/java/io/finflow/core/CoreTransferIT.java) (concurrent debits, bidirectional deadlock test, conservation of money) |
| **2** | **Short DB Transactions (TX1 / TX2)** | Outbound HTTP to `mock-core-esb` is strictly **outside** `@Transactional`, preventing HikariCP pool starvation under latency spikes. | [`Phase1HikariPoolIT`](services/payment-service/src/test/java/io/finflow/payment/e2e/Phase1HikariPoolIT.java) (pool size = 2 under concurrent slow core calls) |
| **3** | **Timeout ≠ Failed** | `CallNotPermittedException` / `BulkheadFullException` → `FAILED` (`503`); post-send timeout → `PENDING_VERIFY` (`202`) resolved by Reconciler (`FOR UPDATE SKIP LOCKED`) via idempotent inquiry. | [`Phase1AcceptanceIT`](services/payment-service/src/test/java/io/finflow/payment/e2e/Phase1AcceptanceIT.java), [`Phase2AcceptanceIT`](services/payment-service/src/test/java/io/finflow/payment/e2e/Phase2AcceptanceIT.java), [`03-chaos-resilience.js`](load-tests/03-chaos-resilience.js) |
| **4** | **Idempotency at Every Layer** | `payment-service` PK `(user_id, idem_key)` + `request_hash` (`200 Replayed`, `409` in-flight, `422` mismatch); `mock-core-esb` `UNIQUE(external_ref)`; Kafka consumers dedupe on `eventId` (ULID). | [`PaymentTransferIT`](services/payment-service/src/test/java/io/finflow/payment/PaymentTransferIT.java), [`NotificationKafkaIT`](services/notification-service/src/test/java/io/finflow/notification/NotificationKafkaIT.java), [`02-idempotency-storm.js`](load-tests/02-idempotency-storm.js) |
| **5** | **Money & ID Precision** | `BigDecimal` / `NUMERIC(19,2)` with explicit `RoundingMode` (no `double`/`float`); `BigInt` minor-unit formatting in UI; 26-char time-sortable **ULID** for `transferId` and `eventId`. | [`CoreTransferIT`](services/mock-core-esb/src/test/java/io/finflow/core/CoreTransferIT.java), [`TransferOrchestrationServiceTest`](services/payment-service/src/test/java/io/finflow/payment/application/TransferOrchestrationServiceTest.java) |
| **6** | **Transactional Outbox** | Business logic writes `outbox_event` atomically in the same DB transaction; relay publishes to Kafka keyed by `transferId` with W3C `traceparent`. | [`Phase3OutboxAndReconIT`](services/payment-service/src/test/java/io/finflow/payment/e2e/Phase3OutboxAndReconIT.java), [`OutboxRelayServiceTest`](services/payment-service/src/test/java/io/finflow/payment/application/OutboxRelayServiceTest.java) |
| **7** | **PII Masking & WORM Audit** | Account numbers masked (`****1234`) in logs and UI by default; strict Java `record` DTOs; SHA-256 hash-chained audit logs archived to MinIO WORM. | [`AccountMaskerTest`](services/payment-service/src/test/java/io/finflow/payment/domain/AccountMaskerTest.java), [`AuditMinioHashChainIT`](services/audit-service/src/test/java/io/finflow/audit/AuditMinioHashChainIT.java) |
| **8** | **State-Machine Integrity** | Every transition guarded by `TransferStatus.canTransitionTo()` + JPA `@Version` optimistic locking; illegal transitions fail fast. | [`TransferStatusTest`](services/payment-service/src/test/java/io/finflow/payment/domain/TransferStatusTest.java), [`ApprovalStatusTest`](services/payment-service/src/test/java/io/finflow/payment/domain/ApprovalStatusTest.java) |

---

## Local Endpoints

| Component | URL | Notes |
|---|---|---|
| **Treasury Operations Console** | http://localhost:3000 | Internal Transfers, Guided Playbook, Chaos Panel, Tx X-Ray, Maker-Checker, WORM Audit, EOD Recon |
| **payment-service** | http://localhost:8081/actuator/health | Sync transfer API, Maker-Checker, Reconciler, Outbox Relay, Resilience4j status |
| **mock-core-esb** | http://localhost:8082/actuator/health | Core ledger + Chaos fault-injection API |
| **notification-service** | http://localhost:8083/actuator/health | STOMP WebSocket + user inbox |
| **audit-service** | http://localhost:8084/actuator/health | SHA-256 hash-chain verifier + MinIO WORM archiver |
| **Kafka UI** | http://localhost:8090 | Inspect `transfer.events` and `audit.events` |
| **MinIO Console** | http://localhost:9001 | Local dev: `finflow` / `finflow_minio_pw` |
| **Prometheus / Grafana** | http://localhost:9090 · http://localhost:3001 | Local dev Grafana: `admin` / `admin` |

---

## Documentation & Engineering Artifacts

- **Interview Demo Script (Vietnamese):** [`docs/DEMO_GUIDE.md`](docs/DEMO_GUIDE.md) — 5-minute step-by-step live demo guide, business talking points, and technical interview Q&A.
- **Engineering Playbook (PDF):** [`docs/FinFlow Engine — Engineering Playbook.pdf`](docs/FinFlow%20Engine%20%E2%80%94%20Engineering%20Playbook.pdf) — end-to-end architecture walkthrough, failure-mode playbooks, and operational runbook.
- **AI Collaboration Log:** [`docs/AI_COLLABORATION_LOG.md`](docs/AI_COLLABORATION_LOG.md) — transparent chronological record of architectural decisions, reviews, and AI-assisted changes across all phases.
- **Phase Specifications:** [`docs/specs/`](docs/specs/)
  - [`00-master-blueprint.md`](docs/specs/00-master-blueprint.md) — single source of truth
  - [`phase-1-spec.md`](docs/specs/phase-1-spec.md) — Sync plane, idempotency, TX1/TX2, Resilience4j, Mock Core & Chaos API
  - [`phase-2-spec.md`](docs/specs/phase-2-spec.md) — Reconciler (`SKIP LOCKED`) & Maker-Checker approval workflow
  - [`phase-3-spec.md`](docs/specs/phase-3-spec.md) — Transactional Outbox relay, Kafka consumers, WORM Audit, EOD Reconciliation
  - [`phase-4-spec.md`](docs/specs/phase-4-spec.md) — Treasury Operations Console UI, k6 suite & Live Demo Runbook
- **Architecture Decision Records:** [`docs/adr/`](docs/adr/) · [`docs/SYSTEM_DESIGN.md`](docs/SYSTEM_DESIGN.md)
- **Cloud Deployment (OCI Always Free + CF Pages/Vercel):** [`docs/DEPLOY_OCI.md`](docs/DEPLOY_OCI.md) — Frontend on Cloudflare Pages/Vercel + Backend/Infra on OCI ARM64 behind Caddy Auto-HTTPS (`-Xmx384m`, optional `--profile observability`)
