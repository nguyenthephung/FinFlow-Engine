---
trigger: always_on
description: Non-negotiable architecture principles for FinFlow Engine (money safety, idempotency, short transactions, outbox).
---

# 01 — Architecture Principles (Non-Negotiable)

FinFlow Engine is a high-reliability internal bank-transfer simulator. Invariants: **zero money loss, zero duplicate debit**.
The master spec lives at `docs/specs/00-master-blueprint.md`. When code and spec disagree, stop and ask.

## Two-Plane Architecture
- **Synchronous plane** (`payment-service` → `mock-core-esb`): the path of money. Fast, idempotent, short DB transactions.
- **Asynchronous plane** (Outbox → Kafka → `notification-service`, `audit-service`, EOD batch): events and post-processing.
  Nothing in the async plane may move money.

## The 8 Rules

1. **Core is the Source of Truth.** Locks in `payment-service` (Redisson) only reduce contention. `mock-core-esb` always
   finalizes with a conditional update:
   `UPDATE core_account SET balance = balance - :amt WHERE account_no = :from AND balance >= :amt`
   and locks both accounts in **ascending `account_no` order** (deadlock avoidance).

2. **Short DB transactions — split TX1 / TX2.** NEVER wrap an outbound HTTP call (`RestClient`/`WebClient`) inside
   `@Transactional`.
   - `TX1`: insert `transfer(PROCESSING)` + `outbox_event` → commit, release the connection.
   - Call `mock-core-esb` **outside** any transaction.
   - `TX2`: update `transfer` (`SUCCESS`/`FAILED`/`PENDING_VERIFY`) + `idempotency_key` + insert `outbox_event`
     (`transfer.events` & `audit.events`).

3. **Timeout ≠ Failed.**
   - `CallNotPermittedException` (breaker OPEN) / `BulkheadFullException` → request was certainly NOT sent →
     `FAILED`, respond `503` + `Retry-After`.
   - `TimeoutException` / I/O error after send → `PENDING_VERIFY`, respond `202 Accepted` + `transferId`; the
     Reconciler resolves it via inquiry by `externalRef`.

4. **Idempotency at every layer.**
   - Client sends `Idempotency-Key` (UUID v4). `payment-service` stores `(user_id, idem_key, request_hash, status)`
     with `PRIMARY KEY (user_id, idem_key)`. Same key + different `request_hash` → `422`. Same key in progress → `409`.
   - `mock-core-esb` dedupes on `X-External-Ref` (= `transferId`) via `UNIQUE(external_ref)`.
   - Kafka consumers dedupe on `eventId` (ULID).

5. **Money & ID types.** Money is `BigDecimal` / `NUMERIC(19,2)` — `double`/`float` are forbidden for amounts.
   Always pass `RoundingMode` explicitly. `transfer.id` and `eventId` are **ULID** (26 chars, time-sortable).

6. **Transactional Outbox.** Never call `KafkaTemplate.send()` from transfer business logic. Write to `outbox_event`
   in the same DB transaction; a relay publishes it. Kafka key = `transferId`.

7. **PII masking & API hygiene.** Mask account numbers (`****1234`) and sensitive data before logging. Never expose
   JPA entities from controllers — use DTOs (Java `record`s).

8. **State-machine integrity.** Every `transfer` status change goes through `TransferStatus.canTransitionTo()` and a
   conditional update guarded by `@Version` (optimistic locking). Illegal transitions throw, never silently pass.

## Retry policy
- `@Retry` is allowed ONLY on idempotent reads (e.g. `GET` inquiry). Never on `POST /transfers` or any money write.

## Observability contract
- Propagate W3C `traceparent` across HTTP and Kafka headers. Every `outbox_event` stores `trace_id`.
- Every service exposes `/actuator/health` and `/actuator/prometheus`.

## Service boundaries & ports
| Service | Port | Database |
|---|---|---|
| payment-service | 8081 | payment_db |
| mock-core-esb | 8082 | core_db |
| notification-service | 8083 | notification_db |
| audit-service | 8084 | audit_db |
| frontend (Next.js) | 3000 | — |

A service must never read or write another service's database. Cross-service communication = HTTP (sync) or Kafka (async).
