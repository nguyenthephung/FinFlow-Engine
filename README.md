# FinFlow Engine

**High-reliability internal bank-transfer simulator & chaos playground** engineered around two non-negotiable financial invariants: **zero money loss** and **zero duplicate debit**.

Built with **Java 21 · Spring Boot 4.2 · PostgreSQL 16 · Redis 7 · Apache Kafka (KRaft) · MinIO (WORM) · React 19 / Vite · Testcontainers · k6**.

[![CI](https://img.shields.io/badge/CI-GitHub%20Actions-2088FF?logo=githubactions&logoColor=white)](.github/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)](services/pom.xml)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot&logoColor=white)](services/pom.xml)
[![Testcontainers](https://img.shields.io/badge/Verification-Testcontainers%20%2B%20k6-2496ED?logo=docker&logoColor=white)](load-tests/)

---

## Two-Plane Architecture

FinFlow separates the **Synchronous Money Plane** (fast, idempotent, short DB transactions) from the **Asynchronous Event Plane** (notifications, tamper-evident WORM audit, EOD reconciliation). Nothing in the async plane ever moves money.

```mermaid
flowchart TB
    UI["Fintech Command Center<br/>React 19 + Vite (:3000)"]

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

    UI -->|"REST + Idempotency-Key"| PAY
    UI -.->|"Chaos Fault Controls"| CORE
    NOTI -.->|"Live STOMP Push"| UI
    PG_PAY -->|"Transactional Outbox Relay"| KAFKA
```

---

## 8 Fintech Invariants & Test Harness Verification

Every architectural rule in [`.agent/rules/01-architecture-principles.md`](.agent/rules/01-architecture-principles.md) is backed by automated Testcontainers integration tests (`./mvnw -B verify`) and k6 stress/chaos suites.

| # | Fintech Invariant | Mechanism | Verified By (Test Harness) |
|---|---|---|---|
| **1** | **Core is Source of Truth** | Conditional SQL debit (`balance >= :amt`) + ascending `account_no` row locking to prevent deadlocks; Redis locks only reduce contention. | [`CoreTransferIT`](services/mock-core-esb/src/test/java/io/finflow/core/CoreTransferIT.java) (concurrent debits, bidirectional deadlock test, conservation of money) |
| **2** | **Short DB Transactions (TX1 / TX2)** | Outbound HTTP to `mock-core-esb` is strictly **outside** `@Transactional`, preventing HikariCP pool starvation under latency spikes. | [`Phase1HikariPoolIT`](services/payment-service/src/test/java/io/finflow/payment/e2e/Phase1HikariPoolIT.java) (pool size = 2 under concurrent slow core calls) |
| **3** | **Timeout ≠ Failed** | `CallNotPermittedException` / `BulkheadFullException` → `FAILED` (`503`); post-send timeout → `PENDING_VERIFY` (`202`) resolved by Reconciler (`FOR UPDATE SKIP LOCKED`) via idempotent inquiry. | [`Phase1AcceptanceIT`](services/payment-service/src/test/java/io/finflow/payment/e2e/Phase1AcceptanceIT.java), [`Phase2AcceptanceIT`](services/payment-service/src/test/java/io/finflow/payment/e2e/Phase2AcceptanceIT.java), [`03-chaos-resilience.js`](load-tests/03-chaos-resilience.js) |
| **4** | **Idempotency at Every Layer** | `payment-service` PK `(user_id, idem_key)` + `request_hash` (`422` on mismatch, `409` in-flight); `mock-core-esb` `UNIQUE(external_ref)`; Kafka consumers dedupe on `eventId` (ULID). | [`PaymentTransferIT`](services/payment-service/src/test/java/io/finflow/payment/PaymentTransferIT.java), [`NotificationKafkaIT`](services/notification-service/src/test/java/io/finflow/notification/NotificationKafkaIT.java), [`02-idempotency-storm.js`](load-tests/02-idempotency-storm.js) |
| **5** | **Money & ID Precision** | `BigDecimal` / `NUMERIC(19,2)` with explicit `RoundingMode` (no `double`/`float`); time-sortable 26-char **ULID** for `transferId` and `eventId`. | [`CoreTransferIT`](services/mock-core-esb/src/test/java/io/finflow/core/CoreTransferIT.java), [`TransferOrchestrationServiceTest`](services/payment-service/src/test/java/io/finflow/payment/application/TransferOrchestrationServiceTest.java) |
| **6** | **Transactional Outbox** | Business logic writes `outbox_event` atomically in the same DB transaction; relay publishes to Kafka keyed by `transferId`. | [`Phase3OutboxAndReconIT`](services/payment-service/src/test/java/io/finflow/payment/e2e/Phase3OutboxAndReconIT.java), [`OutboxRelayServiceTest`](services/payment-service/src/test/java/io/finflow/payment/application/OutboxRelayServiceTest.java) |
| **7** | **PII Masking & WORM Audit** | Account numbers masked (`****1234`) in logs; strict DTO records; SHA-256 hash-chained audit logs archived to MinIO WORM. | [`AccountMaskerTest`](services/payment-service/src/test/java/io/finflow/payment/domain/AccountMaskerTest.java), [`AuditMinioHashChainIT`](services/audit-service/src/test/java/io/finflow/audit/AuditMinioHashChainIT.java) |
| **8** | **State-Machine Integrity** | Every transition guarded by `TransferStatus.canTransitionTo()` + JPA `@Version` optimistic locking; illegal transitions fail fast. | [`TransferStatusTest`](services/payment-service/src/test/java/io/finflow/payment/domain/TransferStatusTest.java), [`ApprovalStatusTest`](services/payment-service/src/test/java/io/finflow/payment/domain/ApprovalStatusTest.java) |

---

## Live Demo in 3 Steps

**Prerequisites:** Docker Desktop (≥ 6 GB RAM), JDK 21, Node.js 20+, and [`k6`](https://k6.io/) (`brew install k6`).

```bash
# 1. Boot infrastructure (Postgres, Redis, Kafka, MinIO, Prometheus, Grafana) + all 4 Spring Boot services
make demo-up

# 2. Launch the Fintech Command Center UI (http://localhost:3000) in a second terminal
make run-frontend

# 3. Run the full k6 Load, Idempotency Storm & Chaos Resilience suite
make load-test
```

When finished, tear down with `make demo-down && make infra-down` (or `make build` to run the full offline Testcontainers verification suite).

### Local Endpoints

| Component | URL | Notes |
|---|---|---|
| **Command Center UI** | http://localhost:3000 | Transfer Studio, Chaos Panel, Tx X-Ray, Maker-Checker, WORM Audit, EOD Recon |
| **payment-service** | http://localhost:8081/actuator/health | Sync transfer API, Maker-Checker, Reconciler, Outbox Relay |
| **mock-core-esb** | http://localhost:8082/actuator/health | Core ledger + Chaos fault-injection API |
| **notification-service** | http://localhost:8083/actuator/health | STOMP WebSocket + user inbox |
| **audit-service** | http://localhost:8084/actuator/health | Hash-chain verifier + MinIO WORM archiver |
| **Kafka UI** | http://localhost:8090 | Inspect `transfer.events` and `audit.events` |
| **MinIO Console** | http://localhost:9001 | Local dev: `finflow` / `finflow_minio_pw` |
| **Prometheus / Grafana** | http://localhost:9090 · http://localhost:3001 | Local dev Grafana: `admin` / `admin` |

---

## Documentation & Engineering Artifacts

- **Engineering Playbook (PDF):** [`docs/FinFlow Engine — Engineering Playbook.pdf`](docs/FinFlow%20Engine%20%E2%80%94%20Engineering%20Playbook.pdf) — end-to-end architecture walkthrough, failure-mode playbooks, and operational runbook.
- **AI Collaboration Log:** [`docs/AI_COLLABORATION_LOG.md`](docs/AI_COLLABORATION_LOG.md) — chronological log of architectural decisions, reviews, and AI-assisted changes across all phases.
- **Phase Specifications:** [`docs/specs/`](docs/specs/)
  - [`00-master-blueprint.md`](docs/specs/00-master-blueprint.md) — single source of truth
  - [`phase-1-spec.md`](docs/specs/phase-1-spec.md) — Sync plane, idempotency, TX1/TX2, Resilience4j, Mock Core & Chaos API
  - [`phase-2-spec.md`](docs/specs/phase-2-spec.md) — Reconciler (`SKIP LOCKED`) & Maker-Checker approval workflow
  - [`phase-3-spec.md`](docs/specs/phase-3-spec.md) — Transactional Outbox relay, Kafka consumers, WORM Audit, EOD Reconciliation
  - [`phase-4-spec.md`](docs/specs/phase-4-spec.md) — Fintech Command Center UI
- **Architecture Decision Records:** [`docs/adr/`](docs/adr/) · [`docs/SYSTEM_DESIGN.md`](docs/SYSTEM_DESIGN.md)
