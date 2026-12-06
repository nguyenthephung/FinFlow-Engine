# FinFlow Engine — System Design

> Status: **skeleton** (Phase 0). Completed in Phase 5. Authoritative requirements: [`specs/00-master-blueprint.md`](specs/00-master-blueprint.md).

## 1. Goals & invariants
- Zero money loss, zero duplicate debit.
- Timeouts never silently become failures (`PENDING_VERIFY` + reconciler).

## 2. Architecture

```mermaid
flowchart LR
  UI["Next.js Command Center :3000"] -->|REST + STOMP| PAY["payment-service :8081"]
  PAY -->|"HTTP (CB + Bulkhead)"| CORE["mock-core-esb :8082"]
  PAY --> PDB[("payment_db")]
  CORE --> CDB[("core_db")]
  PAY -->|"outbox relay"| K{{"Kafka: transfer.events / audit.events"}}
  K --> NOTI["notification-service :8083"]
  K --> AUD["audit-service :8084"]
  NOTI --> NDB[("notification_db")]
  AUD --> ADB[("audit_db")]
  AUD -->|"hash-chained JSONL"| S3[("MinIO WORM bucket")]
  PAY -.-> R[("Redis")]
  NOTI -.-> R
```

## 3. Synchronous plane — TBD (Phase 1–2)
## 4. Asynchronous plane — TBD (Phase 3)
## 5. Failure-mode matrix — TBD
## 6. Observability — TBD
## 7. Load-test results — TBD (Phase 5)
## 8. Architecture Decision Records
- [ADR-0001 — Platform versions & image choices](adr/0001-platform-versions.md)
