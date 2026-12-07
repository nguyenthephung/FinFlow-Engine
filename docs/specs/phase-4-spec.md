# Phase 4 Specification — Fintech Command Center (UI), k6 Load Tests & Live Demo Runbook

- **Status:** `Draft — Pending User Approval`
- **Owner:** `spec-architect`
- **Master Blueprint:** `docs/specs/00-master-blueprint.md` (Phase 4 + Phase 5 k6 & Demo Runbook)
- **Prerequisite Specs:** `docs/specs/phase-1-spec.md`, `docs/specs/phase-2-spec.md`, `docs/specs/phase-3-spec.md`
- **Design System Contract:** `.agent/skills/frontend-taste/SKILL.md`, `.agent/rules/03-frontend-fintech-ui.md`

---

## 1. Context & Goal

Phases 1–3 completed the entire FinFlow Engine backend across 4 Spring Boot 4.2 / Java 21 services (`payment-service :8081`, `mock-core-esb :8082`, `notification-service :8083`, `audit-service :8084`) backed by PostgreSQL 16, Redis 7, Apache Kafka 3.8, MinIO WORM, Prometheus, and Grafana.

Phase 4 delivers the **interactive showcase, resilience proof, and operational runbook** in 3 parts:

1. **Fintech Command Center (`frontend/` — React + Vite + TypeScript):**
   - A **High-Density Fintech Ops Console** strictly adhering to `.agent/skills/frontend-taste/SKILL.md` (zero AI slop, `font-mono tabular-nums`, monospace + 1-click Copy chips, strict green/amber/red semantic colors, 1px hairline borders, 4px grid).
   - Seamless single-origin Vite dev proxy (plus optional dev CORS on the 4 backend services) routing HTTP + WebSocket STOMP traffic cleanly to all 4 services.
   - Exactly **4 operational tabs**:
     - **Tab 1 — Transfer & Maker-Checker Studio** (Transfer form + `Idempotency-Key` generator, **"Fire 5x Duplicate Requests"** parallel storm bench, Live WebSocket Notification Inbox, and `> 50,000,000 VND` Maker-Checker queue with Maker/Checker role switcher).
     - **Tab 2 — Chaos & Fault Injection Panel** (`POST /chaos/config` controls for `NORMAL`, `HIGH_LATENCY`, `TIMEOUT_AFTER_DEBIT`, `CORE_DOWN` + `delayMs`, live Resilience4j Circuit Breaker & Bulkhead indicator, and **Trigger Reconciler Run-Once** button).
     - **Tab 3 — Transaction X-Ray** (Input/select a `transferId` to inspect the end-to-end 6-stage timeline `TX1 → ESB Call → TX2/Reconciler → Outbox → Notification → Audit Hash` correlated by `traceId`).
     - **Tab 4 — Audit Verifier & EOD Reconciliation** (Hash Chain batch viewer, **"Run Integrity Check"** calling `POST /api/v1/audit/verify` with Green/Red verdict, and EOD `recon_exception` table + manual EOD trigger).
2. **k6 Load & Resilience Test Suite (`load-tests/`):**
   - Executable k6 scripts proving throughput, idempotency safety under concurrency, and chaos resilience with strict SLO thresholds (`p99` latency, error rate, and zero-duplicate-debit invariants).
3. **Live Demo Runbook (`Makefile`):**
   - Deterministic one-command/step-by-step targets to boot infrastructure, all 4 Java 21 services, and the Frontend on local macOS/Linux with automatic JDK 21 resolution and health verification.

---

## 2. Rules Touched (from `.agent/rules/01-architecture-principles.md`)

| Rule | How Phase 4 Enforces It |
| :--- | :--- |
| **1. Core is Source of Truth** | Account balances shown in Tab 1/Tab 2 come directly from `mock-core-esb` (`GET /core/accounts`). k6 post-run verification checks `core_ledger_entry` uniqueness and total balance conservation. |
| **2. Short DB Transactions (TX1 / TX2)** | No backend write-path changes. Any optional read-only ops endpoint (`GET /api/v1/resilience/status`) performs zero DB I/O. |
| **3. Timeout ≠ Failed** | Tab 1 & Tab 3 render `202 Accepted` / `PENDING_VERIFY` in **amber** (`amber-400`) with message `"Unknown outcome — Reconciler checking"` — **never** red/error. `503` (Circuit Breaker `OPEN` / Bulkhead full) displays `Retry-After` countdown and red `FAILED` status. |
| **4. Idempotency at Every Layer** | Transfer form generates a UUID v4 `Idempotency-Key` via `crypto.randomUUID()` **once per user intent** and reuses it on retry. "Fire 5x Duplicate Requests" fires 5 parallel `Promise.all` requests with the exact same `Idempotency-Key` and renders per-request HTTP status (`200`, `409`, `X-Idempotent-Replayed: true`). |
| **5. Money & ID Types** | Frontend never performs JS floating-point arithmetic on amounts; amounts travel as strings/decimals formatted via `Intl.NumberFormat('vi-VN')` with `font-mono tabular-nums`. |
| **6. Transactional Outbox** | Tab 3 X-Ray visualizes `outbox_event` (`NEW` → `SENT`) alongside `POST /api/v1/outbox/relay-once` visibility. |
| **7. PII Masking & API Hygiene** | Account numbers render masked (`****0001`) by default in tables/inbox with an explicit opt-in reveal toggle in the transfer form selector. Backend CORS config uses explicit origin allow-lists (`http://localhost:3000`, `http://localhost:5173`), never wildcard `*` with credentials. |
| **8. State-Machine Integrity** | Maker-Checker UI disables illegal state actions based on `ApprovalStatus` (`DRAFT`, `RETURNED`, `PENDING_APPROVAL`, `APPROVED`, `REJECTED`), while still allowing the user to test Segregation of Duties (`checkerId == makerId`) to observe the backend `403 MAKER_CHECKER_SAME_USER` enforcement. |
| **Observability & Boundaries** | Frontend generates/forwards W3C `traceparent` (`00-{32hex}-{16hex}-01`) on transfer requests and surfaces `traceId` with 1-click Copy everywhere. Cross-service X-Ray aggregation happens in the Frontend API client (no cross-DB reads between backend services). |

---

## 3. Part 1 — Fintech Command Center (`frontend/` — React + Vite + TypeScript)

### 3.1. Stack & Project Layout

- **Runtime & Build:** React 19 + Vite 6 + TypeScript (strict mode) + Tailwind CSS v4.
- **Icons:** `lucide-react` exclusively (16px / 1.5 stroke; 14px inside compact badges & copy buttons).
- **WebSocket:** `@stomp/stompjs` connecting natively to `/ws` (proxied to `ws://localhost:8083/ws`), with automatic exponential reconnect (`reconnectDelay: 3000`) and live connection status badge (`CONNECTED` / `RECONNECTING` / `DISCONNECTED`).
- **Dev Server Port:** `3000` (configured in `vite.config.ts` `server.port = 3000` to remain 100% consistent with `.agent/rules/01-architecture-principles.md` port table; configurable via `VITE_PORT`).

```text
frontend/
├── index.html
├── vite.config.ts                 # Proxy rules for 8081, 8082, 8083 (+ws), 8084
├── tsconfig.json
├── package.json
└── src/
    ├── main.tsx
    ├── App.tsx                    # Top bar + 4-tab shell + global health strip
    ├── index.css                  # Tailwind v4 + dark graphite tokens + tabular-nums utilities
    ├── lib/
    │   ├── api/
    │   │   ├── http.ts            # Typed fetch wrapper, ProblemDetail parser, W3C traceparent generator
    │   │   ├── paymentApi.ts      # :8081 transfers, approvals, reconciler, outbox, eod, resilience
    │   │   ├── coreApi.ts         # :8082 accounts, core transfer inquiry, chaos config
    │   │   ├── notificationApi.ts # :8083 inbox, mark-read, notification logs
    │   │   ├── auditApi.ts        # :8084 chain, verify
    │   │   └── xrayAggregator.ts  # Cross-service parallel X-Ray timeline builder
    │   ├── ws/
    │   │   └── useNotificationSocket.ts  # STOMP /ws client + reconnect + live state
    │   ├── format.ts              # VND Intl formatter (string-safe), account masker (****1234), ms/ISO formatters
    │   └── trace.ts               # crypto.randomUUID(), W3C traceparent builder
    ├── components/
    │   ├── shared/
    │   │   ├── CopyableId.tsx     # font-mono + middle-truncation + 1-click Copy button (Check feedback)
    │   │   ├── StatusBadge.tsx    # Strict green/amber/red semantic pill (icon + label)
    │   │   ├── ProblemBanner.tsx  # RFC 9457 ProblemDetail renderer (+ Retry-After countdown)
    │   │   └── ServiceHealthBar.tsx # Live 4-service UP/DOWN strip + active Chaos alert
    │   ├── transfer/              # Tab 1: TransferForm, DuplicateStormPanel, LiveInboxPanel, MakerCheckerPanel
    │   ├── chaos/                 # Tab 2: ChaosControlPanel, CircuitBreakerPanel, ReconcilerTriggerPanel
    │   ├── xray/                  # Tab 3: XRaySearchBar, XRayTimeline, XRayStageDetail
    │   └── audit/                 # Tab 4: AuditChainTable, IntegrityVerifyPanel, EodReconciliationPanel
    └── types/
        └── api.ts                 # Strict TypeScript interfaces matching backend Java record DTOs
```

### 3.2. Vite Proxy Configuration (`vite.config.ts`) & Backend CORS

Because all 4 backend services run on distinct localhost ports (`8081–8084`), Vite acts as the single-origin reverse proxy in development so the browser makes same-origin calls with zero preflight overhead:

| Frontend Request Path | Target Backend | Rewrite / Notes |
| :--- | :--- | :--- |
| `/api/v1/transfers`, `/api/v1/approvals`, `/api/v1/reconciler`, `/api/v1/outbox`, `/api/v1/reconciliation`, `/api/v1/resilience` | `http://localhost:8081` (`payment-service`) | Pass path as-is |
| `/core`, `/chaos` | `http://localhost:8082` (`mock-core-esb`) | Pass path as-is |
| `/api/v1/inbox`, `/api/v1/notifications` | `http://localhost:8083` (`notification-service`) | Pass path as-is |
| `/ws` | `http://localhost:8083` (`notification-service`) | `ws: true`, `changeOrigin: true` (STOMP over native WebSocket) |
| `/api/v1/audit` | `http://localhost:8084` (`audit-service`) | Pass path as-is |
| `/ops/payment/actuator` | `http://localhost:8081` | Rewrite `/ops/payment` → `""` (health & Prometheus metrics) |
| `/ops/core/actuator` | `http://localhost:8082` | Rewrite `/ops/core` → `""` |
| `/ops/notification/actuator` | `http://localhost:8083` | Rewrite `/ops/notification` → `""` |
| `/ops/audit/actuator` | `http://localhost:8084` | Rewrite `/ops/audit` → `""` |

**Backend CORS Strategy (defense-in-depth for direct calls / preview builds):**
- Add a lightweight `CorsConfig` (`WebMvcConfigurer`) in each of the 4 services driven by `${FINFLOW_CORS_ALLOWED_ORIGINS:http://localhost:3000,http://localhost:5173}`:
  - Allowed methods: `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`.
  - Allowed headers: `Content-Type`, `Idempotency-Key`, `X-User-Id`, `X-Operator-Id`, `X-External-Ref`, `traceparent`, `tracestate`.
  - Exposed headers: `X-Idempotent-Replayed`, `Retry-After`, `X-Trace-Id`, `traceparent`.
- `notification-service` already externalizes `WS_ALLOWED_ORIGIN_PATTERNS` (`WebSocketConfig.java`) — default includes `http://localhost:3000` and `http://localhost:5173`.

### 3.3. Minimal Read-Only Backend Additions (Optional, No Money-Path Impact)

To keep Tab 2 and Tab 3 crisp without scraping raw Prometheus text in the browser:
1. **`GET /api/v1/resilience/status`** (`payment-service :8081`):
   - Reads in-memory `CircuitBreaker` (`coreTransfer`) and `Bulkhead` (`coreTransfer`) beans from `ResilienceConfig`. Zero DB/network calls.
   - Response `200 OK`:
     ```json
     {
       "circuitBreaker": {
         "name": "coreTransfer",
         "state": "CLOSED",
         "failureRate": 0.0,
         "bufferedCalls": 5,
         "failedCalls": 0,
         "notPermittedCalls": 0,
         "slidingWindowSize": 10,
         "failureRateThreshold": 50.0
       },
       "bulkhead": {
         "name": "coreTransfer",
         "availableConcurrentCalls": 20,
         "maxAllowedConcurrentCalls": 20
       },
       "timestamp": "2026-12-06T07:00:00.000Z"
     }
     ```
2. **`GET /api/v1/transfers?page=0&size=20`** (`payment-service :8081`):
   - Returns paginated recent transfers ordered by `createdAt DESC` (`TransferPageResponse`) so Tab 3 X-Ray provides a 1-click "Recent Transfers" selector in addition to manual `transferId` input.

---

### 3.4. UI Shell & Visual System (Enforcing `frontend-taste`)

- **Shell:** Full-viewport dark graphite console (`#09090b` canvas, `#111114` panels, `1px` `border-zinc-800` hairlines, `4px–6px` sharp radii).
- **Top Command Header (`48px` height):**
  - Left: Flat brand wordmark `FinFlow Engine` + quiet mono tag `OPS CONSOLE`.
  - Center: **4-tab navigation bar** (32px height, hairline active underline/surface step — no pill glows):
    1. `Transfer & Approvals`
    2. `Chaos & Resilience`
    3. `Transaction X-Ray`
    4. `Audit & EOD Recon`
  - Right: Compact 4-service health indicator strip (`8081`, `8082`, `8083`, `8084` — green/red dot + port) + **Active Chaos Warning Chip** (visible globally in amber/red whenever `mock-core-esb` mode != `NORMAL`).
- **Global Rules Across All 4 Tabs:**
  - Every amount, balance, latency (`ms`), count, and rate uses `font-mono tabular-nums` and right-aligns in tables.
  - Every `transferId`, `Idempotency-Key`, `traceId`, `approvalId`, `coreTxnId`, and `SHA-256 Hash` renders via `<CopyableId />` (monospace + 1-click Copy).
  - Zero emojis, zero gradients, zero neon glows, zero `transition-all`.

---

### 3.5. Detailed Specification of the 4 Tabs

#### Tab 1 — Transfer & Maker-Checker Studio
**Layout:** Asymmetric 2-column desktop workspace (`grid-cols-12`, `gap-4`):
- **Left Column (7 cols):**
  1. **Core Accounts Strip (Compact Table):** Fetches `GET /core/accounts`, displays seeded accounts (`****0001`..`****0006`), owner name, status badge (`ACTIVE` green / `FROZEN` red), and live balance (`tabular-nums`, right-aligned) with manual `Refresh` button.
  2. **Synchronous Transfer Form:**
     - `X-User-Id` selector/input (e.g. `user-001`).
     - `fromAccount` / `toAccount` dropdowns populated from Core accounts.
     - `amount` (VND string input; shows subtle inline hint when `> 50,000,000 VND`: `"Exceeds 50,000,000 VND — will require Maker-Checker approval"`).
     - `description` input.
     - **`Idempotency-Key` bar:** Monospace UUID v4 field + `Regenerate` button (`crypto.randomUUID()`) + 1-click Copy. Key is preserved across retries of the same intent until the user explicitly clicks `Regenerate` or starts a new transfer.
     - **Primary Actions (2 buttons max):**
       - `Submit transfer` (`POST /api/v1/transfers`) → displays response banner (`200 OK` green `SUCCESS`, `202 Accepted` amber `PENDING_VERIFY` + `"Inspect in X-Ray"` jump link, `409`/`422`/`503` via `<ProblemBanner />` with `Retry-After` timer).
       - `Fire 5x Duplicate Requests` → fires **5 concurrent `POST /api/v1/transfers`** via `Promise.all` sharing the **exact same `Idempotency-Key` and payload**, measuring client-side duration (`ms`) per request.
  3. **5x Duplicate Storm Results Table:**
     - Columns: `Req #` | `HTTP Status` | `Replayed` (`X-Idempotent-Replayed`) | `Transfer Status` | `transferId` (`<CopyableId />`) | `Latency (ms)` (`tabular-nums`).
     - Summary bar below table: e.g., `5 sent · 1 primary / 4 replay or 409 · Core debited once (verify via balance delta)`.
- **Right Column (5 cols):**
  1. **Live Notification Inbox (WebSocket Real-Time):**
     - Header: `Notification Inbox` + active `userId` + live STOMP indicator (green live dot `CONNECTED`, amber `RECONNECTING`, red `DISCONNECTED`).
     - Hydrates initial items from `GET /api/v1/notifications/inbox?userId={userId}&limit=30`, then prepends real-time frames arriving on `/topic/users/{userId}/notifications` (deduplicated client-side by `eventId`).
     - Each row: event type badge, masked body text, timestamp, `transferId` + `traceId` `<CopyableId />`, and `Mark read` action (`POST /api/v1/notifications/inbox/{id}/read`).
  2. **Maker-Checker Queue (`> 50,000,000 VND`):**
     - **Role Switcher Segmented Control:** `Maker (maker-01)` | `Checker (checker-01)` (plus editable user ID to test `maker-01` attempting to approve own request → demonstrates backend `403 MAKER_CHECKER_SAME_USER` Segregation of Duties block!).
     - **Maker actions:** `New >50M draft` (`POST /api/v1/approvals`), `Submit` (`POST /api/v1/approvals/{id}/submit`), `Edit` on `DRAFT`/`RETURNED` (`PUT /api/v1/approvals/{id}`).
     - **Checker actions:** `Approve` (`POST /api/v1/approvals/{id}/approve` — triggers Phase 1 sync transfer & displays linked `transferId`), `Return` (`POST /api/v1/approvals/{id}/return` with reason), `Reject` (`POST /api/v1/approvals/{id}/reject` with reason).
     - Status filter (`ALL`, `DRAFT`, `PENDING_APPROVAL`, `APPROVED`, `RETURNED`, `REJECTED`), `amount` (`tabular-nums`), `approvalId` & linked `transferId` (`<CopyableId />`).

---

#### Tab 2 — Chaos & Fault Injection Panel
**Layout:** 3-panel operational control deck (`grid-cols-12`, `gap-4`):
1. **Mock Core ESB Chaos Controller (6 cols — `GET/POST /chaos/config` on `:8082`):**
   - 4 radio/segmented mode cards (flat dark surface + hairline border, semantic accent on active selection only):
     - `NORMAL` (green) — Healthy ACID ledger, `0 ms` delay.
     - `HIGH_LATENCY` (amber) — Sleep `delayMs` **before** DB commit; tests HikariCP pool isolation (Rule 2).
     - `TIMEOUT_AFTER_DEBIT` (amber) — **Commits** debit to `core_db` first, then sleeps `delayMs` (`default 5000ms > 3000ms` read timeout) → forces `202 PENDING_VERIFY` for Reconciler recovery.
     - `CORE_DOWN` (red) — Instant `503 CORE_SYSTEM_UNAVAILABLE`, zero DB writes → trips Circuit Breaker `OPEN`.
   - `delayMs` numeric input + quick preset chips (`0 ms`, `1500 ms`, `3500 ms`, `5000 ms`, `10000 ms`; validated `[0, 60000]`).
   - Action button: `Apply chaos config` + `Reset to NORMAL`. Shows `updatedAt` timestamp.
2. **Resilience4j Circuit Breaker & Bulkhead Telemetry (6 cols — polled every `2000ms` from `GET /api/v1/resilience/status`):**
   - **Circuit Breaker Status Lamp & Metrics:**
     - Large semantic state badge: `CLOSED` (green), `HALF_OPEN` (amber), `OPEN` (red).
     - Numeric KPIs (`tabular-nums`): `Failure Rate %` (vs `50%` threshold), `Buffered Calls` (`/ 10`), `Failed Calls`, `Not Permitted (Fail-Fast)`.
   - **Bulkhead Telemetry:** `Available Permits` (`20 / 20`) with a single flat horizontal neutral/semantic utilization bar.
3. **Recovery & Ops Controls (12 cols):**
   - **Reconciler Manual Trigger:** `Trigger Reconciler Run-Once` (`POST /api/v1/reconciler/run-once`) → renders compact result counters (`claimed`, `resolvedSuccess`, `resolvedFailed`, `rescheduled`, `escalatedManualReview`, `skippedConcurrent`).
   - **Outbox Relay Manual Trigger:** `Relay Outbox Once` (`POST /api/v1/outbox/relay-once`) → renders (`claimed`, `sent`, `failed`).
   - **Manual Review Escalation Queue (`GET /api/v1/transfers/manual-review`):** Compact table of `MANUAL_REVIEW` transfers with inline `Resolve SUCCESS` (requires `coreTxnId` + `reason`) / `Resolve FAILED` (requires `reason`) calling `POST /api/v1/transfers/{id}/manual-resolve`.

---

#### Tab 3 — Transaction X-Ray
**Layout:** Search/Picker Header + 6-Stage Horizontal/Vertical Correlation Timeline + Inspector Drawer:
1. **Lookup Bar:**
   - Monospace `transferId` input (`26-char ULID`) + `Inspect transfer` button + `Auto-refresh (2s)` toggle (for watching `PENDING_VERIFY` → `SUCCESS` live!).
   - Quick-pick dropdown/list of recent `transferId`s (from `GET /api/v1/transfers` + transfers created in the current browser session).
2. **Correlation Summary Strip:**
   - `transferId` (`<CopyableId />`), `traceId` (`<CopyableId />`), `coreTxnId` (`<CopyableId />`), masked `fromAccount → toAccount`, `amount` (`tabular-nums`), overall `TransferStatus` badge, and total end-to-end elapsed time (`ms`).
3. **6-Stage Visual Timeline (Aggregated across all 4 services):**

| Stage | Data Source | Displayed Details & Status Semantics |
| :--- | :--- | :--- |
| **1. TX1 — Transfer & Idempotency** | `payment-service` (`GET /api/v1/transfers/{id}/xray`) | `transfer.createdAt`, `idempotency.status` (`IN_PROGRESS`/`COMPLETED`), `responseCode`, initial `TRANSFER_INITIATED` outbox row. |
| **2. ESB Call — Mock Core Ledger** | `mock-core-esb` (`GET /core/transfers?ref={id}`) | `coreTxnId`, `status: POSTED`, `processedAt` (green); or `404 CORE_TXN_NOT_FOUND` (neutral/red if never debited); or `503` if Core is currently in `CORE_DOWN`. |
| **3. TX2 / Reconciler — Finalization** | `payment-service` (`transfer` fields) | Final `transfer.status` (`SUCCESS` green, `PENDING_VERIFY` amber, `MANUAL_REVIEW` violet, `FAILED` red), `checkAttempts`, `failCode`, `updatedAt`, delta `updatedAt - createdAt` (`ms`). |
| **4. Outbox Relay** | `payment-service` (`outboxEvents[]`) | Table of outbox rows (`id`, `topic`, `eventType`, `status: NEW/SENT`, `traceId`, `createdAt`). |
| **5. Notification Delivery** | `notification-service` (`GET /api/v1/notifications/logs?eventId=...`) | Per-channel status (`INBOX_WS`, `SMS`, `EMAIL` → `SENT` green / `FAILED` amber / `DLT` red, `attempts`, `sentAt`). |
| **6. Audit WORM Hash Chain** | `audit-service` (`GET /api/v1/audit/chain?aggregateId={id}`) | MinIO `objectKey`, `partition`, `offset`, `prevHash` (`<CopyableId />`), `hash` (`<CopyableId />`). |

---

#### Tab 4 — Audit Verifier & EOD Reconciliation
**Layout:** 2 stacked full-width operational panels:
1. **Panel A — Audit WORM Hash Chain & Integrity Verifier (`audit-service :8084`):**
   - **Header Controls:** Topic selector (`audit.events`), optional partition filter, `Refresh chain` (`GET /api/v1/audit/chain?topic=audit.events&limit=50`), and primary button **`Run Integrity Check`** (`POST /api/v1/audit/verify?topic=audit.events`).
   - **Integrity Verdict Banner:**
     - `VALID` → Crisp **Green** (`emerald`) banner: `CHAIN VALID`, `totalFilesVerified`, `totalRecordsVerified`, `verifiedAt`, per-partition `headHash` (`<CopyableId />`).
     - `TAMPERED` → Crisp **Red** (`red`) banner: `TAMPER DETECTED` + exact error table (`errorType`, `objectKey`, `lineNumber`, `offset`, `expectedHash` vs `actualHash`, `detail`).
   - **Checkpoints & Batch Hash Chain Table:**
     - Partition checkpoint summary strip (`partition`, `lastOffset`, `totalRecords`, `lastObjectKey`, `lastHash`).
     - Dense table of records: `Partition / Offset` | `Object Key` | `Event Type` | `Aggregate ID` (`<CopyableId />`) | `prevHash` (`<CopyableId />`) | `SHA-256 hash` (`<CopyableId />`).
2. **Panel B — EOD T+0 Reconciliation (`payment-service :8081`):**
   - **Header Controls:** Date picker (`YYYY-MM-DD`, defaults to today UTC), status filter (`ALL`, `OPEN`, `INVESTIGATING`, `RESOLVED`), type filter (`MISSING_IN_CORE`, `MISSING_IN_PAYMENT`, `AMOUNT_MISMATCH`, `STATUS_MISMATCH`), and primary button **`Trigger EOD Reconciliation`** (`POST /api/v1/reconciliation/eod?date={date}`).
   - **Last Run Summary Strip:** `paymentCount`, `coreCount`, `matchedCount`, `exceptionsCreated`, `paymentTotalAmount` vs `coreTotalAmount` (`tabular-nums`).
   - **`recon_exception` Table (`GET /api/v1/reconciliation/exceptions`):**
     - Columns: `Exception ID` | `Date` | `Transfer ID` (`<CopyableId />`) | `Type` | `Payment Amt` | `Core Amt` | `Status` (`OPEN` amber / `INVESTIGATING` amber / `RESOLVED` green) | `Actions`.
     - Inline status transition action (`PATCH /api/v1/reconciliation/exceptions/{id}` with `X-Operator-Id` and `resolutionNote`) for `OPEN → INVESTIGATING → RESOLVED`.

---

## 4. Sequence Diagrams

### 4.1. Tab 1 — "Fire 5x Duplicate Requests" Storm & Live WebSocket Inbox

```mermaid
sequenceDiagram
    actor Ops as Operator (Browser :3000)
    participant Vite as Vite Proxy (:3000)
    participant Pay as payment-service (:8081)
    participant Core as mock-core-esb (:8082)
    participant Kafka as Kafka (transfer.events)
    participant Noti as notification-service (:8083)

    Ops->>Ops: Generate 1 UUID v4 Idempotency-Key
    par 5 Parallel Requests (Same Idempotency-Key)
        Ops->>Vite: POST /api/v1/transfers (#1..#5)
        Vite->>Pay: Forward POST /api/v1/transfers
    end
    Note over Pay: PK(user_id, idem_key) INSERT ON CONFLICT DO NOTHING
    Pay-->>Ops: 1x Primary -> TX1 -> Core POST /core/transfers -> TX2 -> 200 OK
    Pay-->>Ops: 4x Concurrent -> 409 IN_PROGRESS or 200 (X-Idempotent-Replayed: true)
    Pay->>Core: Exactly 1 ACID debit (X-External-Ref = transferId)
    Pay->>Kafka: Outbox Relay publishes TRANSFER_COMPLETED (traceparent)
    Kafka->>Noti: noti-ws-inbox persists user_inbox -> STOMP push
    Noti-->>Vite: WS Frame /topic/users/{userId}/notifications
    Vite-->>Ops: Live Inbox prepends notification + traceId
```

### 4.2. Tab 2 + Tab 3 — Chaos `TIMEOUT_AFTER_DEBIT` → Reconciler Recovery → X-Ray

```mermaid
sequenceDiagram
    actor Ops as Operator (Browser :3000)
    participant Core as mock-core-esb (:8082)
    participant Pay as payment-service (:8081)
    participant Noti as notification-service (:8083)
    participant Audit as audit-service (:8084)

    Ops->>Core: POST /chaos/config { mode: TIMEOUT_AFTER_DEBIT, delayMs: 5000 }
    Ops->>Pay: POST /api/v1/transfers (Idempotency-Key K1)
    Pay->>Core: POST /core/transfers (X-External-Ref = T1)
    Note over Core: Commits debit to core_db, then sleeps 5000ms
    Note over Pay: Read timeout at 3000ms -> TX2 marks PENDING_VERIFY
    Pay-->>Ops: 202 Accepted { transferId: T1, status: PENDING_VERIFY }
    Ops->>Core: POST /chaos/config { mode: NORMAL, delayMs: 0 }
    Ops->>Pay: POST /api/v1/reconciler/run-once
    Pay->>Core: GET /core/transfers?ref=T1 (Resilience4j Retry)
    Core-->>Pay: 200 OK { status: POSTED, coreTxnId }
    Note over Pay: TX-Finalize: PENDING_VERIFY -> SUCCESS + Outbox
    par Tab 3 X-Ray Parallel Aggregation
        Ops->>Pay: GET /api/v1/transfers/T1/xray
        Ops->>Core: GET /core/transfers?ref=T1
        Ops->>Noti: GET /api/v1/notifications/logs?eventId=...
        Ops->>Audit: GET /api/v1/audit/chain?aggregateId=T1
    end
    Note over Ops: Renders 6-stage timeline correlated by traceId
```

---

## 5. Failure-Mode Matrix (Frontend & Proxy Layer)

| Failure Mode | Detection | UI Reaction | Final Visual State |
| :--- | :--- | :--- | :--- |
| **Backend service down (e.g. `:8084` stopped)** | Vite proxy returns `502`/`504` or `/ops/*/actuator/health` fails | Health strip marks port red (`DOWN`); panel shows non-blocking inline error + `Retry` button without crashing other tabs. | Isolated panel error; other 3 services remain usable. |
| **WebSocket disconnect (`:8083` restart)** | STOMP `onWebSocketClose` / `onStompError` | Live dot turns amber `RECONNECTING`, auto-reconnects every 3s; on reconnect, re-fetches `GET /api/v1/notifications/inbox` to recover missed messages. | Zero lost notifications (`user_inbox` is source of truth). |
| **Core `TIMEOUT_AFTER_DEBIT` (`202 Accepted`)** | HTTP `202` + `status === "PENDING_VERIFY"` | Render **amber** status banner (never red) with `transferId` `<CopyableId />` and direct button `"Open in X-Ray"`. | Operator tracks recovery via Reconciler. |
| **Circuit Breaker `OPEN` / Bulkhead Full (`503`)** | HTTP `503` + `Retry-After` header + `ProblemDetail.code` | Render red `<ProblemBanner />` displaying `code` (`CORE_CIRCUIT_OPEN` / `CORE_BULKHEAD_FULL`) and live `Retry-After` countdown. | Submit stays safe; `Idempotency-Key` preserved for retry. |
| **Maker tries to approve own >50M request (`403`)** | HTTP `403` + `code === "MAKER_CHECKER_SAME_USER"` | Render `<ProblemBanner />` explaining Segregation of Duties violation; queue state unchanged. | `PENDING_APPROVAL` preserved; Checker role required. |
| **Audit WORM Tamper Detected (`TAMPERED`)** | `POST /api/v1/audit/verify` returns `status === "TAMPERED"` | Red alert banner + exact table of corrupted `objectKey`, `lineNumber`, `offset`, `expectedHash`, `actualHash`. | Pinpoints 1-byte tamper immediately. |

---

## 6. Part 2 — k6 Load & Resilience Test Suite (`load-tests/`)

### 6.1. Directory Structure

```text
load-tests/
├── lib/
│   ├── config.js                  # Base URLs (PAYMENT_URL=:8081, CORE_URL=:8082), seeded accounts
│   └── helpers.js                 # UUID v4 generator, W3C traceparent builder, Chaos config helper
├── 01-happy-path.js               # Sustained throughput & latency benchmark
├── 02-idempotency-storm.js        # Concurrent duplicate Idempotency-Key stress test
└── 03-chaos-resilience.js         # Fault injection (HIGH_LATENCY -> TIMEOUT_AFTER_DEBIT -> CORE_DOWN -> Recovery)
```

### 6.2. Scenario Specifications & Thresholds

#### Scenario 1 — `01-happy-path.js` (Sustained Sync Transfer Throughput)
- **Profile:** `ramping-arrival-rate` or `ramping-vus`:
  - Ramp `0 → 30 VUs` over `15s`, hold `30 VUs` for `45s`, ramp down `10s` (total `70s`).
- **Behavior:**
  - `setup()`: Resets `mock-core-esb` to `NORMAL` (`POST /chaos/config`), snapshots sum of seeded `ACTIVE` account balances (`GET /core/accounts`).
  - Each VU generates a unique UUID v4 `Idempotency-Key`, rotates active account pairs (`1000000001`..`1000000005`), transfers small deterministic amounts (`10000.00` VND, well below `50M` threshold) with W3C `traceparent`.
  - `teardown()`: Re-queries `GET /core/accounts` and asserts **total balance conservation (`SUM(balance) == initialSum`)**.
- **Thresholds (Hard Pass/Fail):**
  - `http_req_duration{scenario:happy_path}`: **`p(95) < 250ms`**, **`p(99) < 500ms`**.
  - `http_req_failed{scenario:happy_path}`: **`rate < 0.01`** (< 1%).
  - `checks`: **`rate > 0.99`** (status `200`, `status === "SUCCESS"`, `coreTxnId != null`).

#### Scenario 2 — `02-idempotency-storm.js` (Duplicate Idempotency Storm)
- **Profile:** `per-vu-iterations`: `20 VUs × 10 waves` (`200` total concurrent requests across `10` distinct shared `Idempotency-Key`s — each wave fires `20` simultaneous requests with the **exact same `Idempotency-Key` and identical payload**).
- **Behavior:**
  - `setup()`: Resets Chaos to `NORMAL`, pre-generates `10` UUID v4 keys (one per wave) + snapshots initial balance of `1000000001`.
  - Each iteration `i` uses `sharedKeys[i]` with identical `(fromAccount: "1000000001", toAccount: "1000000002", amount: 50000.00)`.
  - Allowed HTTP responses: **`200 OK`** (primary or idempotent replay) or **`409 Conflict`** (`IDEMPOTENCY_IN_PROGRESS`). Any `5xx` or unexpected status fails the check.
  - `teardown()`: Asserts `initialBalance - finalBalance === 10 * 50000.00` (proves **zero duplicate debit** across 200 concurrent duplicate requests!).
- **Thresholds (Hard Pass/Fail):**
  - `http_req_duration`: **`p(99) < 800ms`**.
  - `unexpected_status_rate` (custom `Rate` metric: anything other than `200` or `409`): **`rate == 0`**.
  - `zero_duplicate_debit_check`: **`rate == 1.0`** (`100%` exact balance delta).

#### Scenario 3 — `03-chaos-resilience.js` (Chaos Injection, Circuit Breaker & Reconciler Recovery)
- **Profile:** 4 sequential phases orchestrated via k6 `scenarios` with `startTime`:
  1. **Phase A (`0s–15s`, `HIGH_LATENCY 1200ms`, 10 VUs):** Verifies HikariCP pool isolation — transfers succeed (`200 OK`) without pool starvation.
  2. **Phase B (`15s–30s`, `TIMEOUT_AFTER_DEBIT 4500ms`, 5 VUs):** Verifies Rule 3 (`Timeout ≠ Failed`) — responses return **`202 Accepted`** with `status === "PENDING_VERIFY"`. Collects returned `transferId`s.
  3. **Phase C (`30s–45s`, `CORE_DOWN`, 10 VUs):** Trips Resilience4j Circuit Breaker to `OPEN`; verifies fast-fail **`503 Service Unavailable`** with `Retry-After` header and **`p(95) < 100ms`** once breaker is `OPEN`.
  4. **Phase D (`teardown`):** Resets Chaos to `NORMAL`, invokes `POST /api/v1/reconciler/run-once` (polling up to 3 times), and verifies `PENDING_VERIFY` transfers from Phase B recover to `SUCCESS` and total Core balance remains conserved.
- **Thresholds (Hard Pass/Fail):**
  - `phase_a_success_rate`: **`rate > 0.95`**.
  - `phase_b_pending_verify_rate`: **`rate > 0.95`** (HTTP `202` + `PENDING_VERIFY`, **zero** false `FAILED`).
  - `phase_c_fail_fast_duration` (`http_req_duration{phase:core_down_open}`): **`p(95) < 100ms`**, **`p(99) < 250ms`**.
  - `phase_c_status_503_rate`: **`rate > 0.95`**.

---

## 7. Part 3 — Live Demo Runbook (`Makefile`)

### 7.1. JDK 21 Auto-Resolution & Existing Target Enhancements

`Makefile` currently uses `JAVA_HOME ?= $(shell /usr/libexec/java_home -v 21 2>/dev/null)`, which can be shadowed if the user's shell already exports an older `JAVA_HOME`. Phase 4 hardens this via a dedicated `JDK21_HOME` variable (overridable, defaulting to `/usr/libexec/java_home -v 21` on macOS or `$JAVA_HOME` on Linux) and exports `JAVA_HOME := $(JDK21_HOME)` for all Maven/Java targets.

### 7.2. New & Updated `Makefile` Targets

| Target | Purpose | Implementation Outline |
| :--- | :--- | :--- |
| `make demo-up` | **One-command full stack boot** for Live Demo | 1. Runs `make infra-up` and waits for Postgres, Redis, Kafka, MinIO healthy.<br>2. Pre-builds/compiles services once with JDK 21 (`./mvnw -B -DskipTests package`).<br>3. Launches all 4 Spring Boot jars in background (writing logs to `.demo/logs/{core,payment,notification,audit}.log` and PIDs to `.demo/pids/*.pid`).<br>4. Waits up to 60s until `make health` reports `200` on `8081`, `8082`, `8083`, `8084`.<br>5. Prints live URLs (Command Center `:3000`, Kafka UI `:8090`, MinIO `:9001`, Prometheus `:9090`, Grafana `:3001`) and instructs to run `make fe-dev` (or starts it). |
| `make demo-down` | Clean shutdown of all 4 background services | Reads `.demo/pids/*.pid`, sends `SIGTERM` (graceful Spring Boot shutdown), cleans `.demo/pids/`. (Leaves Docker infra running unless `make infra-down` is called.) |
| `make demo-logs` | Tail all 4 service logs simultaneously | `tail -f .demo/logs/*.log` |
| `make health` | Extended health check | Prints HTTP status + `status` field for `8081`, `8082`, `8083`, `8084` AND checks Frontend `:3000`. |
| `make load-happy` | Run k6 Happy Path | `k6 run load-tests/01-happy-path.js` |
| `make load-idem` | Run k6 Idempotency Storm | `k6 run load-tests/02-idempotency-storm.js` |
| `make load-chaos` | Run k6 Chaos Resilience | `k6 run load-tests/03-chaos-resilience.js` |
| `make load-all` | Run all 3 k6 suites sequentially | Runs `load-happy` → `load-idem` → `load-chaos` with summary output. |

*(Ensure `.demo/` is added to `.gitignore` so logs/PIDs are never committed.)*

### 7.3. 5-Minute Live Demo Script (Included in Runbook)
1. **Boot:** `make demo-up && make fe-dev` → open `http://localhost:3000` (all 4 health dots green).
2. **Demo 1 — Idempotency Storm (Tab 1):** Click `Fire 5x Duplicate Requests` → show 1 primary + 4 replay/409, balance debited **once**, and live WebSocket notification popping in Inbox.
3. **Demo 2 — Maker-Checker 4-Eyes (Tab 1):** Enter `75,000,000` VND → show `422 APPROVAL_REQUIRED` → create & submit draft as `maker-01` → attempt approve as `maker-01` (`403` Segregation of Duties) → switch to `checker-01` → `Approve` → instant settlement.
4. **Demo 3 — Chaos `TIMEOUT_AFTER_DEBIT` & X-Ray (Tab 2 → Tab 1 → Tab 3):** Set `TIMEOUT_AFTER_DEBIT (5000ms)` → submit transfer (`202 PENDING_VERIFY` amber) → reset `NORMAL` → click `Trigger Reconciler Run-Once` → jump to **Tab 3 Transaction X-Ray** to walk the 6 stages + `traceId`.
5. **Demo 4 — Circuit Breaker Fast-Fail (Tab 2):** Set `CORE_DOWN` → fire transfers → watch Circuit Breaker flip to **Red `OPEN`** and fail-fast `< 50ms` (`503 + Retry-After`).
6. **Demo 5 — Audit WORM & EOD Recon (Tab 4):** Click `Run Integrity Check` (`VALID` green) + `Trigger EOD Reconciliation` (`0` exceptions or inspect any injected mismatch).
7. **Demo 6 — k6 Load Proof:** Run `make load-all` and observe Grafana (`http://localhost:3001`).

---

## 8. Acceptance Tests (Given / When / Then)

1. **AT-1 (Vite Proxy & Single-Origin Routing):**
   - *Given* all 4 services (`8081–8084`) and Vite dev server (`:3000`) are running,
   - *When* the user opens `http://localhost:3000` and navigates across all 4 tabs,
   - *Then* zero CORS errors appear in browser console, all 4 service health badges show `UP` (green), and STOMP WebSocket `/ws` connects with status `CONNECTED`.
2. **AT-2 (Tab 1 — 5x Duplicate Requests & Zero Duplicate Debit):**
   - *Given* account `1000000001` has balance `B`,
   - *When* the user enters `100,000.00` VND and clicks **Fire 5x Duplicate Requests**,
   - *Then* the results table displays 5 rows (1 primary `200` + 4 `200 X-Idempotent-Replayed: true` or `409`), the Core account balance decreases by **exactly `100,000.00` VND**, and 1 notification arrives in the Live WebSocket Inbox.
3. **AT-3 (Tab 1 — Maker-Checker Segregation of Duties):**
   - *Given* a `75,000,000.00` VND approval draft submitted by `maker-01`,
   - *When* `maker-01` clicks `Approve`, *Then* the UI shows RFC 9457 `403 MAKER_CHECKER_SAME_USER` banner;
   - *When* the user switches role to `checker-01` and clicks `Approve`, *Then* status becomes `APPROVED` with a clickable `transferId` (`<CopyableId />`).
4. **AT-4 (Tab 2 — Chaos `TIMEOUT_AFTER_DEBIT` + `CORE_DOWN` Circuit Breaker):**
   - *Given* Chaos mode is set to `TIMEOUT_AFTER_DEBIT (5000ms)`,
   - *When* a transfer is submitted, *Then* UI displays amber `PENDING_VERIFY` (not red), and after resetting `NORMAL` + clicking `Trigger Reconciler Run-Once`, the transfer transitions to `SUCCESS`.
   - *When* Chaos mode is set to `CORE_DOWN` and 5+ transfers are fired, *Then* the Circuit Breaker lamp flips to red `OPEN` within 2s.
5. **AT-5 (Tab 3 — Transaction X-Ray 6-Stage Correlation):**
   - *Given* a completed transfer `T1`,
   - *When* the user enters `T1` in Transaction X-Ray,
   - *Then* all 6 stages (`TX1`, `ESB Call`, `TX2/Reconciler`, `Outbox`, `Notification`, `Audit Hash`) populate with matching `traceId`, `tabular-nums` latencies, and 1-click Copy buttons on `transferId`, `traceId`, `coreTxnId`, and `SHA-256 hash`.
6. **AT-6 (Tab 4 — Audit Integrity Check & EOD Reconciliation):**
   - *Given* audit events written to MinIO WORM,
   - *When* the user clicks `Run Integrity Check`, *Then* `POST /api/v1/audit/verify` returns `VALID` (green banner with verified file/record count);
   - *When* the user clicks `Trigger EOD Reconciliation`, *Then* `POST /api/v1/reconciliation/eod` executes and refreshes the `recon_exception` table.
7. **AT-7 (Frontend Taste & Build Quality Gate):**
   - *Given* the implemented `frontend/` codebase,
   - *When* running `npm run typecheck`, `npm run lint`, and `npm run build`,
   - *Then* all 3 commands pass with 0 errors, and manual audit against `.agent/skills/frontend-taste/SKILL.md` confirms zero gradients/glows/emojis and `tabular-nums` + `<CopyableId />` compliance.
8. **AT-8 (k6 Load & Chaos Suite):**
   - *Given* local infra + 4 services running via `make demo-up`,
   - *When* running `make load-all`,
   - *Then* all 3 scripts (`01-happy-path.js`, `02-idempotency-storm.js`, `03-chaos-resilience.js`) exit with code `0` and pass all `p99`, error-rate, and zero-duplicate-debit balance conservation thresholds.

---

## 9. Open Questions (Confirm Before Implementation)

1. **Frontend Stack (`frontend/`):** Phase 0 scaffolded Next.js 16 in `frontend/` (and `.agent/rules/03-frontend-fintech-ui.md` currently references Next.js), whereas this Phase 4 request specifies **React + Vite + TypeScript + Vite proxy**. Please confirm:
   - **(Recommended)** Replace the Phase 0 Next.js skeleton in `frontend/` with **React 19 + Vite + TypeScript + Tailwind CSS v4** on port `:3000` (and update `.agent/rules/03-frontend-fintech-ui.md` to reflect React/Vite), **OR** keep Next.js?
2. **Two Lightweight Read-Only Endpoints in `payment-service`:** Approve adding:
   - `GET /api/v1/resilience/status` (live Circuit Breaker + Bulkhead JSON for Tab 2, zero DB calls), and
   - `GET /api/v1/transfers?page=0&size=20` (recent transfers list for Tab 3 X-Ray picker),
   plus dev `CorsConfig` across the 4 services?
3. **k6 Folder Name:** Keep `load-tests/` as requested in Phase 4 (recommended), or rename to `k6-tests/` to match `00-master-blueprint.md` §3?
4. **Implementation Order:** Proceed in 3 clean parts — **(Part 1)** Minor backend read-only/CORS additions + `Makefile` Demo Runbook → **(Part 2)** React/Vite Fintech Command Center (4 tabs) → **(Part 3)** `load-tests/` k6 suite & full E2E verification?
