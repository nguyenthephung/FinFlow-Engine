# AI Collaboration Log

Transparent record of how AI coding agents contributed to FinFlow Engine. Each entry: what was asked, what the AI
produced, what the human reviewed/changed, and how it was verified. This log is part of the portfolio — be honest.

## Template
```markdown
### YYYY-MM-DD — Phase N — <short title>
- **Agent / model:** <tool + model>
- **Prompt / goal:** <what was asked>
- **AI output:** <files / components produced>
- **Human decisions & corrections:** <what you accepted, rejected, changed — and why>
- **Verification:** <commands run, tests, screenshots>
- **Lessons / follow-ups:** <...>
```

---

### 2026-12-06 — Phase 0 — Scaffolding & infrastructure
- **Agent / model:** Google Antigravity (Claude Opus)
- **Prompt / goal:** Execute Phase 0 of `docs/specs/00-master-blueprint.md`; frontend = Next.js.
- **AI output:**
  - Monorepo layout, `AGENTS.md`, `.agent/rules/` (3 rules) and `.agent/skills/` (4 skills, `SKILL.md` format).
  - `infra/docker-compose.yml`: PostgreSQL 16 (4 DBs, one owner role each), Redis 7, Kafka 3.8 KRaft + topic init,
    Kafka UI, MinIO with object-lock WORM bucket, Prometheus, Grafana (provisioned datasource + overview dashboard).
  - Maven multi-module `services/` (Spring Boot 4.2, Java 21, virtual threads) — 4 service skeletons with Actuator,
    Prometheus, Flyway, Testcontainers integration tests.
  - `frontend/` Next.js (App Router, TS, Tailwind v4, shadcn/ui) with a system-status page.
- **Human decisions & corrections:**
  - Frontend: Next.js chosen over Angular.
  - Spring Boot **4.2** instead of 3.x: 3.x is no longer offered by Spring Initializr and OSS support for 3.5 ended;
    4.x satisfies the blueprint's "3.4+" requirement. (See `docs/adr/0001-platform-versions.md`.)
  - MinIO image: official `minio/minio` images are no longer published → `pgsty/minio` community build (same server/API).
  - Kafka UI: `kafbat/kafka-ui` (maintained fork) instead of the archived `provectuslabs/kafka-ui`.
- **Verification:** `docker compose up -d` → all containers healthy, init jobs exit 0; `./mvnw verify` → 4 services
  build, Testcontainers ITs assert `/actuator/health` = UP (db UP) and Prometheus metrics; `npm run build` passes.
- **Lessons / follow-ups:** Phase 1 starts with the `spec-architect` skill for `mock-core-esb` + `payment-service`.

---

### 2026-12-06 — Phase 1 — Specification (`mock-core-esb` + synchronous `payment-service`)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Write the detailed Phase 1 specification (`mock-core-esb` + synchronous transfer flow of `payment-service`) in `docs/specs/phase-1-spec.md` following `.agent/skills/spec-architect/SKILL.md` and `docs/specs/00-master-blueprint.md`, without writing code.
- **AI output:**
  - `docs/specs/phase-1-spec.md`: API contracts (RFC 9457 `ProblemDetail`), Flyway DDL (`core_db` & `payment_db`), TX1/TX2 & Redisson lock boundaries, Resilience4j CircuitBreaker/Bulkhead rules, `TransferStatus` state machine, Mermaid sequence diagrams (happy path + `TIMEOUT_AFTER_DEBIT`), failure-mode matrix, outbox event schemas, observability, acceptance/concurrency/chaos tests, and open questions.
- **Human decisions & corrections:** Pending user review & approval.
- **Verification:** Spec reviewed against all 8 architecture rules in `.agent/rules/01-architecture-principles.md`, `.agent/rules/02-spring-boot-conventions.md`, and `docs/specs/00-master-blueprint.md`.
- **Lessons / follow-ups:** Confirm open questions (Maker-Checker threshold in Phase 1, `503` idempotency behavior, Resilience4j/Redisson core libs on Spring Boot 4.2) before starting implementation with `backend-implementer`.

---

### 2026-12-06 — Phase 1 (Part 1) — `mock-core-esb` Implementation
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Finalize Phase 1 spec Section 12 decisions (no 50M threshold block in Phase 1, keep `idempotency_key = COMPLETED (503)` on 503, use Resilience4j/Redisson core libraries + explicit `@Configuration` on Boot 4.2, Bulkhead `maxWaitDuration = 0`) and implement `mock-core-esb` end-to-end (Flyway `V1`/`V2`, ascending `account_no` locking, `X-External-Ref` dedupe, Chaos Control API) with JDK 21 Makefile build/test verification.
- **AI output:**
  - Updated `docs/specs/phase-1-spec.md` (status `Approved`, Bulkhead `maxWaitDuration = 0`, Section 12 decisions recorded).
  - Added `ulid-creator` to `services/mock-core-esb/pom.xml`.
  - Flyway migrations `V1__init_core_schema.sql` (`core_account`, `core_ledger_entry`, constraints & indexes) and `V2__seed_core_accounts.sql` (5 active + 1 frozen account).
  - Domain (`CoreAccount`, `CoreLedgerEntry`, `AccountStatus`, `LedgerStatus`, `ChaosMode`, `ChaosConfig`, `AccountMasker`, domain exceptions), Infrastructure (`CoreAccountRepository` with `ORDER BY account_no ASC FOR UPDATE` & conditional `balance >= :amount` debit, `CoreLedgerEntryRepository`), Application (`ChaosService`, `CoreLedgerTxService`, `CoreTransferService` with Chaos sleep strictly outside `@Transactional`), and API (`CoreTransferController`, `CoreAccountController`, `ChaosController`, RFC 9457 `GlobalExceptionHandler`).
  - Tests: `AccountMaskerTest`, `ChaosServiceTest` (5 unit tests), `CoreTransferIT` (8 Testcontainers PostgreSQL 16 integration, concurrency, bidirectional deadlock-avoidance, and chaos tests) + `ActuatorEndpointsIT` (2 tests).
- **Human decisions & corrections:** Confirmed Section 12 decisions and Bulkhead `maxWaitDuration = 0` before implementation.
- **Verification:** `make build JAVA_HOME="$(/usr/libexec/java_home -v 21)"` → BUILD SUCCESS across all 4 modules (`mock-core-esb`: 5 unit tests + 10 Testcontainers ITs, 0 failures, 0 deprecation warnings).
- **Lessons / follow-ups:** Spring Boot 4.2 / Spring Framework 7 deprecates `HttpStatus.UNPROCESSABLE_ENTITY` in favor of `UNPROCESSABLE_CONTENT` (RFC 9110). Next step: implement `payment-service` (Phase 1 Part 2).

---

### 2026-12-06 — Phase 1 (Part 2) — `payment-service` Synchronous Transfer Plane
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Implement the synchronous transfer plane for `payment-service` per `docs/specs/phase-1-spec.md`: Flyway `V1`, Redisson fail-open distributed lock, TX1 → `RestClient` + Resilience4j Bulkhead (`maxWaitDuration = 0`) / CircuitBreaker (no retry) → TX2, `outbox_event`, `AccountMasker`, and X-Ray API, then verify build & tests with JDK 21 via `Makefile`.
- **AI output:**
  - Managed Resilience4j `2.3.0` (`resilience4j-circuitbreaker`, `resilience4j-bulkhead`, `resilience4j-micrometer`) and Redisson `3.45.0` (`org.redisson:redisson`) core libraries in `services/pom.xml` and `services/payment-service/pom.xml` with pure Spring Boot 4.2 `@Configuration` (`ResilienceConfig`, `RedissonClientHolder`, `CoreClientConfig`, `TraceContextFilter`).
  - Flyway `V1__init_payment_schema.sql` (`idempotency_key`, `transfer`, `outbox_event`, constraints, partial indexes).
  - Domain: `TransferStatus` (`canTransitionTo()`), `Transfer` (`@Version`), `IdempotencyKey`, `OutboxEvent`, `RequestHashCalculator`, `UuidV4Validator`, `AccountMasker`, domain exceptions.
  - Infrastructure: `IdempotencyKeyRepository` (`ON CONFLICT DO NOTHING`), `TransferRepository` (version + status guarded conditional update), `OutboxEventRepository`, `AccountLockManager` (Redisson `RLock` fail-open), `CoreBankingClient` (`Bulkhead → CircuitBreaker → RestClient`, no retry, `ConnectException` vs timeout distinction, W3C `traceparent` forwarding).
  - Application & API: `TransferTxService` (TX1/TX2 + masked `transfer.events` / `audit.events` outbox), `TransferOrchestrationService` (no `@Transactional` across HTTP), `TransferQueryService`, `TransferController` (`POST /api/v1/transfers`, `GET /{id}`, `GET /{id}/xray`), `GlobalExceptionHandler` (RFC 9457 `ProblemDetail` + `Retry-After`).
  - Tests: 12 unit tests (`TransferStatusTest`, `RequestHashCalculatorTest`, `UuidV4ValidatorTest`, `AccountMaskerTest`, `TransferOrchestrationServiceTest`) + 8 Testcontainers PostgreSQL 16 + Redis 7 ITs (`PaymentTransferIT`, `ActuatorEndpointsIT`).
- **Human decisions & corrections:** Applied finalized Section 12 decisions (no 50M threshold block in Phase 1, `COMPLETED (503)` idempotency on 503, core Resilience4j/Redisson + `@Configuration`, Bulkhead `maxWaitDuration = 0`).
- **Verification:** `make build JAVA_HOME="$(/usr/libexec/java_home -v 21)"` → BUILD SUCCESS across all 4 modules (`payment-service`: 12 unit tests + 8 Testcontainers PostgreSQL 16 & Redis 7 ITs; `mock-core-esb`: 5 unit tests + 10 ITs; 0 failures).
- **Lessons / follow-ups:** PostgreSQL `JSONB` normalizes key ordering on storage/read, so JSON replay assertions should compare parsed `JsonNode` trees rather than raw strings. Next: `chaos-qa-engineer` + `security-auditor` review before moving to Phase 2.

---

### 2026-12-06 — Phase 1 (Audit & QA) — Security Audit + 9 E2E Testcontainers Acceptance Tests
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Review `mock-core-esb` and `payment-service` per `security-auditor` & `chaos-qa-engineer` skills, and implement a Testcontainers E2E Test Harness covering all 9 Acceptance Tests in `docs/specs/phase-1-spec.md` Section 11, then run via `Makefile` with JDK 21.
- **AI output:**
  - Security & architecture audit of `mock-core-esb` and `payment-service`: 0 Critical / 0 High findings; fixed 1 Medium (added `TraceContextFilter` in `mock-core-esb` to populate `MDC.traceId` from `traceparent`) and 2 Low (`Retry-After: 5` on replayed `CORE_BULKHEAD_FULL` in `TransferOrchestrationService`, `@Pattern("^[A-Za-z0-9]+$")` on `CoreTransferRequest`); kept `health.show-details: always` for dev.
  - Reordered `<module>mock-core-esb</module>` before `<module>payment-service</module>` in `services/pom.xml` so `mock-core-esb` jar is packaged before `payment-service` E2E ITs run.
  - Created real end-to-end Testcontainers harness in `services/payment-service/src/test/java/io/finflow/payment/e2e/`:
    - `Phase1E2EEnvironment.java`: manages `payment_db` (Postgres 16), `core_db` (Postgres 16), Redis 7, and a real `mock-core-esb` child JVM process + SQL invariant checks (`SUM(balance)`, duplicate `external_ref`).
    - `Phase1AcceptanceIT.java`: Acceptance Tests #1–#8 (Happy path + outbox, Idempotency replay & 422 mismatch, 10× 422 keeps breaker CLOSED, 20 parallel same-key debited once, 20 parallel different-key never negative, 20+20 bidirectional A↔B zero deadlocks, Chaos `TIMEOUT_AFTER_DEBIT` 5000ms → 202 `PENDING_VERIFY` + Core `POSTED`, Chaos `CORE_DOWN` → breaker `OPEN` + fail-fast `< 50ms` + 0 HTTP calls to Core).
    - `Phase1HikariPoolIT.java`: Acceptance Test #9 (`HIGH_LATENCY` 2000ms, HikariCP `maximum-pool-size=2`, `connection-timeout=1500ms`, 5 parallel transfers all return 200 OK).
- **Human decisions & corrections:** Approved fixing the 1 Medium + 2 Low code audit findings while keeping `health.show-details: always` for dev.
- **Verification:** `JAVA_HOME=$(/usr/libexec/java_home -v 21) make build` → BUILD SUCCESS in 53.8s after audit fixes (all 4 modules pass; `Phase1AcceptanceIT`: 8/8 PASS; `Phase1HikariPoolIT`: 1/1 PASS; total 48 tests across all modules, 0 failures, 0 errors).
- **Lessons / follow-ups:** Running real `mock-core-esb` as an isolated child JVM against its own Postgres Testcontainer avoids Flyway `V1__` classpath collisions while validating real HTTP/TCP timeouts, Chaos endpoints, and SQL invariants. Note: `Makefile` uses `JAVA_HOME ?= ...` so pass `JAVA_HOME=$(/usr/libexec/java_home -v 21)` when shell already exports an older `JAVA_HOME`.


---

### 2026-12-06 — Phase 2 — Specification (Reconciler Worker `SKIP LOCKED` & Maker-Checker)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Write the detailed Phase 2 specification in `docs/specs/phase-2-spec.md` covering two `payment-service` extensions: (1) Reconciler Worker (`FOR UPDATE SKIP LOCKED`, `GET /core/transfers?ref={transferId}` with Resilience4j Retry exponential backoff + jitter, escalating backoff schedule, `MANUAL_REVIEW` + Operator manual-resolve API) and (2) Maker-Checker for transfers `> 50,000,000 VND` (`transfer_approval` Flyway `V2`, state machine `DRAFT → PENDING_APPROVAL → APPROVED/REJECTED/RETURNED`, hard block `checkerId != makerId`, Redisson lock `approval:{id}` + `@Version`, feeding into Phase 1 synchronous transfer flow). No Java code written.
- **AI output:**
  - `docs/specs/phase-2-spec.md`: API contracts (RFC 9457 `ProblemDetail`), Flyway `V2__add_transfer_approval.sql` DDL & DB-level `chk_approval_checker_not_maker` constraint, Claim-and-Release (`TX-Claim` → HTTP Inquiry outside TX → `TX-Finalize`) and `TX-Approve` → Phase 1 Sync Transfer → `TX-Link` transaction boundaries, `TransferStatus` & `ApprovalStatus` state machines, 3 Mermaid sequence diagrams (Reconciler happy/escalation + Maker-Checker concurrent race), failure-mode matrix, outbox event schemas, Micrometer metrics, 8 Given/When/Then acceptance/concurrency/chaos tests, and 3 open questions.
- **Human decisions & corrections:** Pending user review & approval.
- **Verification:** Reviewed against `.agent/skills/spec-architect/SKILL.md`, `.agent/rules/01-architecture-principles.md`, `.agent/rules/02-spring-boot-conventions.md`, `docs/specs/00-master-blueprint.md`, and `docs/specs/phase-1-spec.md`.
- **Lessons / follow-ups:** Confirm the 3 open questions (impact on Phase 1 Acceptance Test #3 for 60M transfer, HTTP status on `APPROVED` + Core `FAILED`, Resilience4j `resilience4j-retry` core lib on Spring Boot 4.2) before starting Phase 2 implementation.


---

### 2026-12-06 — Phase 2 (Part 1) — Reconciler Worker (`SKIP LOCKED`) & Manual Review API (`payment-service`)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Implement the complete Reconciler Worker (`FOR UPDATE SKIP LOCKED` for due `PENDING_VERIFY` and stale `PROCESSING`, `GET /core/transfers?ref=...` with Resilience4j Retry exponential backoff + jitter, `canTransitionTo()` + `@Version` guarded updates, `idempotency_key` sync + `outbox_event`, and Operator `MANUAL_REVIEW` API) in `payment-service` per `docs/specs/phase-2-spec.md`, then compile and run unit tests with JDK 21.
- **AI output:**
  - Added `resilience4j-retry` (`2.3.0`) to `services/pom.xml` and `services/payment-service/pom.xml`, plus `finflow.reconciler.*` config in `application.yml` and `FinflowProperties`.
  - Configured `RetryRegistry` + `coreInquiryRetry` (`IntervalFunction.ofExponentialRandomBackoff`, `TaggedRetryMetrics`) in `ResilienceConfig`, enabled `@EnableScheduling` in `PaymentServiceApplication`, and added W3C `TraceContextFilter.newTraceContext()` for background cycles.
  - Infrastructure: `CoreBankingClient.inquireTransfer(transferId)` (`GET /core/transfers?ref=...` decorated with Resilience4j Retry, 404 ignored, 5xx/timeout retried, `traceparent` propagated, Micrometer timer), `TransferRepository.claimDueTransfers` (`FOR UPDATE SKIP LOCKED` + lease extension), `reconcileTransition`, and `findByStatusOrderByUpdatedAtDesc`.
  - Domain & Application: `CoreTxnNotFoundException`, `InvalidTransferStateException`, `ReconcilerTxService` (short `TX-Claim` / `TX-Finalize`, `canTransitionTo()` + `@Version` guard, `idempotency_key` completion sync for recovered `PROCESSING`, masked `transfer.events` & `audit.events` outbox), `ReconcilerService` (no `@Transactional`, grace window for 404, escalating backoff, `MANUAL_REVIEW` escalation, Micrometer metrics), `ReconcilerScheduler` (`@ConditionalOnProperty`), and `ManualReviewService`.
  - API: `GET /api/v1/transfers/manual-review`, `POST /api/v1/transfers/{id}/manual-resolve`, `POST /api/v1/reconciler/run-once` (`ReconcilerController`), DTO records (`ManualReviewItemResponse`, `ManualReviewPageResponse`, `ManualResolveRequest`), and `409 INVALID_TRANSFER_STATE` mapping in `GlobalExceptionHandler`.
  - Unit tests: `ReconcilerServiceTest` (8), `ReconcilerTxServiceTest` (6), `ManualReviewServiceTest` (5), `CoreBankingClientInquiryRetryTest` (3).
- **Human decisions & corrections:** Implemented using core `resilience4j-retry` + pure Spring `@Configuration` consistent with Phase 1.
- **Verification:** `cd services && JAVA_HOME=/Users/macbook/Library/Java/JavaVirtualMachines/ms-21.0.12.1/Contents/Home ./mvnw -pl payment-service -am test-compile test` → BUILD SUCCESS (`Tests run: 34, Failures: 0, Errors: 0, Skipped: 0`).
- **Lessons / follow-ups:** Next step in Phase 2: implement Maker-Checker workflow (`V2__add_transfer_approval.sql`, `ApprovalService`, `ApprovalController`) and full Testcontainers E2E / concurrency acceptance tests for both Reconciler and Maker-Checker.


---

### 2026-12-06 — Phase 2 (Part 2) — Maker-Checker Workflow (> 50,000,000 VND) (`payment-service`)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Implement the Maker-Checker workflow for transfers `> 50,000,000.00 VND` in `payment-service` per `docs/specs/phase-2-spec.md` (Flyway `V2__add_transfer_approval.sql`, state machine `DRAFT → PENDING_APPROVAL → APPROVED/REJECTED/RETURNED`, hard block `checkerId != makerId`, Redisson lock `finflow:lock:approval:{id}` + `@Version` optimistic lock, and integration into Phase 1 synchronous transfer flow after `APPROVED`), then verify with `./mvnw -B test-compile` on JDK 21.
- **AI output:**
  - Flyway migration `services/payment-service/src/main/resources/db/migration/V2__add_transfer_approval.sql` (`transfer_approval` with `chk_approval_distinct_accounts`, `chk_approval_checker_not_maker`, `transfer_idem_key UUID UNIQUE`, `transfer_id CHAR(26) UNIQUE REFERENCES transfer(id)`, plus `idx_transfer_manual_review`).
  - Config: `finflow.maker-checker.{enabled,threshold-vnd}` in `application.yml` and `FinflowProperties`.
  - Domain: `ApprovalStatus` (`canTransitionTo()`), `TransferApproval` (`@Version`), and 8 domain exceptions (`ApprovalRequiredException`, `ApprovalThresholdNotMetException`, `ApprovalNotFoundException`, `MakerCheckerSameUserException`, `ApprovalMakerMismatchException`, `ApprovalLockContentionException`, `ApprovalAlreadyDecidedException`, `InvalidApprovalStateException`).
  - Infrastructure: `TransferApprovalRepository` (version + status + `maker_id <> :checkerId` conditional updates, `linkTransferId`, filtered query), `ApprovalLockManager` (Redisson `finflow:lock:approval:{id}` fail-open outer lock).
  - Application & Phase 1 Integration: `TransferOrchestrationService` (`execute()` enforces `> 50,000,000.00 VND` → `422 APPROVAL_REQUIRED`; internal `executeApprovedTransfer()` bypasses the gate), `ApprovalTxService` (`TX-Approve`, `TX-Link`, Maker create/edit/submit, Checker reject/return, masked `audit.events` outbox, Micrometer metrics), `ApprovalOrchestrationService` (no `@Transactional` across Phase 1 Core call).
  - API: `ApprovalController` (`/api/v1/approvals` CRUD, `submit`, `approve`, `reject`, `return`, list/get), DTO records, and RFC 9457 `ProblemDetail` mappings in `GlobalExceptionHandler`.
  - Unit tests: `ApprovalStatusTest` (2), `ApprovalTxServiceTest` (5), `ApprovalOrchestrationServiceTest` (2), plus 2 new threshold/bypass tests in `TransferOrchestrationServiceTest`.
- **Human decisions & corrections:** Followed `docs/specs/phase-2-spec.md` Section 3.3.D (keep `APPROVED` + linked `transferId` and return `422`/`503` ProblemDetail enriched with `approvalId` & `transferId` when Core rejects or is unavailable).
- **Verification:** `JAVA_HOME=/Users/macbook/Library/Java/JavaVirtualMachines/ms-21.0.12.1/Contents/Home ./mvnw -B test-compile` (all 5 modules) and `./mvnw -B -pl payment-service -am test` → BUILD SUCCESS (`Tests run: 45, Failures: 0, Errors: 0, Skipped: 0`).
- **Lessons / follow-ups:** Next: write Testcontainers integration & concurrency tests for Phase 2 (Reconciler `SKIP LOCKED` + Maker-Checker 10 parallel checkers race + DB `chk_approval_checker_not_maker`) and update `Phase1AcceptanceIT` test #3 (60M transfer vs 50M Maker-Checker threshold).


---

### 2026-12-06 — Phase 2 (Audit & QA) — Security Audit + 8 E2E Testcontainers Acceptance Tests
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Perform static code & security review of Phase 2 `payment-service` (Reconciler Worker, Manual Review API, Maker-Checker) per `security-auditor` & `chaos-qa-engineer` skills, write a Testcontainers E2E Test Harness covering all 8 Acceptance Tests in `docs/specs/phase-2-spec.md`, and run full regression (`./mvnw -B verify` on JDK 21).
- **AI output:**
  - Static code & security audit of Reconciler, Manual Review, and Maker-Checker: 0 Critical / 0 High security vulnerabilities (all 4 architecture invariants verified: Claim-and-Release split TX, `FOR UPDATE SKIP LOCKED` for both `PENDING_VERIFY` and stale `PROCESSING`, Resilience4j `Retry` strictly on `GET /core/transfers?ref=`, `checkerId != makerId` at service/SQL/DB constraint + `canTransitionTo()` + `@Version` + PII masking). Flagged Medium/Low findings (spec vs prompt note on `idempotency_key` update for `PENDING_VERIFY -> SUCCESS`, batch loop exception isolation in `ReconcilerService`, spoofable `X-User-Id`/`X-Operator-Id` headers pending auth, CRLF/length validation on `ReconcilerController` header).
  - Created `services/payment-service/src/test/java/io/finflow/payment/e2e/Phase2AcceptanceIT.java`: 8 Testcontainers E2E Acceptance Tests (`TIMEOUT_AFTER_DEBIT` recovery, stale `PROCESSING` recovery with `idempotency_key` 200/503 sync, `CORE_DOWN` max-attempts → `MANUAL_REVIEW` + Operator manual resolve `FAILED`/`SUCCESS`, 10 parallel Reconciler workers `SKIP LOCKED`, >50M threshold enforcement, full Maker-Checker lifecycle `DRAFT → RETURNED → Edit → Resubmit → APPROVED`, Segregation of Duties 403 + PostgreSQL `chk_approval_checker_not_maker`, and 10 parallel Checkers `CountDownLatch` race → 1 wins 200, 9 get 409, Core debited once).
  - Isolated Phase 1 tests (`Phase1AcceptanceIT`, `Phase1HikariPoolIT`, `PaymentTransferIT`) with `finflow.maker-checker.enabled=false` and `finflow.reconciler.enabled=false` so Phase 1's 60M insufficient-funds test does not collide with Phase 2's 50M Maker-Checker gate.
- **Human decisions & corrections:** Pending user review on audit findings (especially whether `PENDING_VERIFY -> SUCCESS` should also update `idempotency_key` to `200`, or keep `phase-2-spec.md` §5.1 behavior).
- **Verification:** `cd services && JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw -B verify` → BUILD SUCCESS in 57.4s across all 5 modules (89 total tests: `mock-core-esb` 5 unit + 10 IT, `payment-service` 45 unit + 25 IT including 9 Phase 1 E2E + 8 Phase 2 E2E, `notification-service` 2 IT, `audit-service` 2 IT; 0 failures, 0 errors).
- **Lessons / follow-ups:** Phase 2 is verified and ready for user sign-off before proceeding to Phase 3 (Outbox Relay + Kafka + `notification-service` + `audit-service` WORM + EOD Batch).


---

### 2026-12-06 — Phase 3 — Specification (Asynchronous Plane: Outbox Relay, Notification, Audit WORM & EOD Reconciliation)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Write the detailed Phase 3 specification in `docs/specs/phase-3-spec.md` covering 4 components: (1) Outbox Relay in `payment-service` (`FOR UPDATE SKIP LOCKED`, short Claim-and-Release TX outside `KafkaTemplate.send()`, `traceId`/`traceparent` propagation), (2) `notification-service` (Flyway `V1` `notification_log`/`user_inbox`, 2 independent consumer groups `noti-ws-inbox` and `noti-sms-email`, `UNIQUE(event_id, channel)` dedupe, `@RetryableTopic` + DLT), (3) `audit-service` (Flyway `V1` `audit_batch_checkpoint`/`audit_batch_manifest`, SHA-256 hash chain `SHA256(prevHash + canonicalJson(record))`, MinIO WORM `.jsonl`, `POST /api/v1/audit/verify` 1-byte tamper detection), and (4) EOD Reconciliation T+0 (`GET /core/statements?date=...` in `mock-core-esb`, Flyway `V3` `recon_exception`, `POST /api/v1/reconciliation/eod?date=...` detecting `MISSING_IN_CORE`, `MISSING_IN_PAYMENT`, `AMOUNT_MISMATCH`, `STATUS_MISMATCH`), plus Testcontainers Acceptance Tests (Kafka + MinIO + Postgres) and Open Questions. No Java code written.
- **AI output:**
  - `docs/specs/phase-3-spec.md`: Complete 4-part architectural & API spec, Flyway DDLs (`payment_db` `V3`, `notification_db` `V1`, `audit_db` `V1`), Claim-and-Release TX boundaries, independent Kafka consumer & retry/DLT topology, deterministic canonical JSON + SHA-256 hash chain verifier, EOD T+0 matching rules, 2 Mermaid sequence diagrams, failure-mode matrix, Micrometer observability, 11 Testcontainers Acceptance Tests, and 4 Open Questions.
- **Human decisions & corrections:** Pending user review & approval.
- **Verification:** Reviewed against `.agent/skills/spec-architect/SKILL.md`, `.agent/rules/01-architecture-principles.md`, `.agent/rules/02-spring-boot-conventions.md`, `infra/docker-compose.yml`, and `docs/specs/{00-master-blueprint,phase-1-spec,phase-2-spec}.md`.
- **Lessons / follow-ups:** Confirm the 4 open questions (Spring Batch vs plain service for EOD, AWS SDK v2 S3 vs `io.minio:minio` on Boot 4.2, `200 OK` vs `409` on `TAMPERED` verify result, and 3-part implementation order) before starting Phase 3 implementation.

---

### 2026-12-06 — Phase 3 (Part 1) — Outbox Relay (`payment-service`) & EOD Reconciliation (`mock-core-esb` + `payment-service`)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Implement Phase 3 Part 1 per `docs/specs/phase-3-spec.md`: (1) Outbox Relay in `payment-service` with `FOR UPDATE SKIP LOCKED`, short TX split from `KafkaTemplate.send()`, `traceId`/`traceparent` header propagation, and `SENT` update; (2) EOD Reconciliation T+0 with `GET /core/statements` in `mock-core-esb`, Flyway `V3__phase3_outbox_and_recon.sql` (`outbox_event` lease/retry columns + `recon_exception`), EOD job, and manual trigger / exception APIs in `payment-service`; verify `./mvnw -B test-compile` with JDK 21.
- **AI output:**
  - `services/payment-service/pom.xml` & `application.yml`: added `spring-boot-starter-kafka`, durable Kafka producer settings (`acks=all`, `enable.idempotence=true`, `retries=3`, `max.in.flight.requests.per.connection=5`), `OutboxProperties`, and `EodReconProperties`.
  - `services/payment-service/src/main/resources/db/migration/V3__phase3_outbox_and_recon.sql`: added `locked_until`, `retry_count`, `last_error` to `outbox_event` and created `recon_exception` with `UNIQUE (recon_date, transfer_id, type)`.
  - Outbox Relay (`payment-service`): updated `OutboxEvent` & `OutboxEventRepository` (`claimBatch` with `FOR UPDATE SKIP LOCKED`, `markSent`, `markFailed`), `OutboxRelayTxService` (short TX-Claim / TX-MarkSent), `OutboxRelayService` (outside `@Transactional`, propagates `eventId`, `eventType`, `aggregateId`, `X-Trace-Id`, `traceparent`, exponential backoff + PII masking), `OutboxRelayScheduler`, `OutboxController` (`POST /api/v1/outbox/relay-once`).
  - EOD Reconciliation (`mock-core-esb`): `CoreLedgerEntryRepository` daily range & sum queries, `CoreTransferService.getDailyStatements`, `CoreStatementController` (`GET /core/statements?date=YYYY-MM-DD&page=&size=`) with `CORE_DOWN` 503 handling and DTOs.
  - EOD Reconciliation (`payment-service`): `ReconException`, `ReconExceptionType`, `ReconExceptionStatus` (`canTransitionTo()`), `ReconExceptionRepository` (`ON CONFLICT DO NOTHING` + version-guarded `transitionStatus`), `CoreBankingClient.fetchStatements` (Resilience4j Retry + `traceparent`), `EodReconciliationTxService`, `EodReconciliationService` (4 discrepancy types + midnight-boundary lookup), `EodReconciliationScheduler`, `EodReconciliationController` (`POST /api/v1/reconciliation/eod`, `GET /api/v1/reconciliation/exceptions`, `PATCH /api/v1/reconciliation/exceptions/{id}`), and `GlobalExceptionHandler` updates.
  - Unit tests: `ReconExceptionStatusTest`, `OutboxRelayServiceTest`, `EodReconciliationServiceTest`.
- **Human decisions & corrections:** Implemented EOD Reconciliation as a clean chunked/paginated service (`EodReconciliationService` + `EodReconciliationScheduler` + REST trigger) without pulling Spring Batch metadata tables into `payment_db`.
- **Verification:** `JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw -B test-compile` and `./mvnw -B test` → BUILD SUCCESS across all 5 Maven modules (`mock-core-esb`: 5 unit tests, `payment-service`: 56 unit tests, 0 failures).
- **Lessons / follow-ups:** `outbox_event.aggregate_id` is `CHAR(26)` ULID while `event_key` carries `reconDate` (`YYYY-MM-DD`) for `EOD_RECONCILIATION_COMPLETED`. Next: Phase 3 Part 2 (`notification-service`), Part 3 (`audit-service`), and Testcontainers Kafka/MinIO E2E tests.

---

### 2026-12-06 — Phase 3 (Part 2) — `notification-service` (2 Consumer Groups, WebSocket/Inbox, SMS/Email Mock, `@RetryableTopic` + DLT)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Implement `notification-service` per `docs/specs/phase-3-spec.md`: Flyway `V1` (`notification_log`, `user_inbox`), 2 separate Kafka consumer groups (`noti-ws-inbox` & `noti-sms-email`), idempotency via `PRIMARY KEY (event_id, channel)`, persist `user_inbox` before WebSocket STOMP push, `@RetryableTopic` + isolated DLT per group, and REST APIs (`GET /api/v1/notifications/inbox`, `GET /api/v1/inbox`, `POST .../read`, `GET /api/v1/notifications/logs`); verify `./mvnw -B test-compile` with JDK 21.
- **AI output:**
  - `services/notification-service/pom.xml` & `application.yml`: added `ulid-creator`, `spring-boot-starter-kafka`, `spring-boot-starter-websocket`, Kafka consumer/producer/admin settings, and `finflow.notification.*` properties.
  - `V1__init_notification_schema.sql`: created `notification_log` (`PRIMARY KEY (event_id, channel)`) and `user_inbox` (`UNIQUE (event_id)` + unread partial index).
  - Config: `NotificationProperties`, `WebSocketConfig` (`/ws` & `/ws-sockjs`, `/topic`, `/app`), `TraceContextFilter`, `KafkaTraceContext` (restores `traceId` / `traceparent` from Kafka headers into MDC).
  - Domain & Infrastructure: `NotificationChannel`, `NotificationStatus`, `NotificationLog` / `NotificationLogId`, `UserInbox`, `TransferEventPayload`, `NotificationMessageFormatter` (guarantees masked accounts), `NotificationLogRepository` (`ON CONFLICT DO NOTHING`, `reclaimFailed`, `markSent`, `markFailed`, `markDlt`), `UserInboxRepository`, `MockSmsEmailGateway` (supports `fail-sms-for-users` & `X-Simulate-Failure` header).
  - Application & Consumers: `NotificationTxService` (short TXs only), `WsInboxNotificationService` (persists `user_inbox` before STOMP push), `SmsEmailNotificationService` (skips `TRANSFER_INITIATED`, independent `SMS`/`EMAIL` channels), `WsInboxKafkaConsumer` (`noti-ws-inbox`, `-ws-retry-*`, `-ws-dlt`), `SmsEmailKafkaConsumer` (`noti-sms-email`, `-sms-retry-*`, `-sms-dlt`), using Spring Kafka 4.2 `@RetryableTopic` + `@BackOff` + `@DltHandler`.
  - API: `InboxController` (`GET /api/v1/notifications/inbox` & `/api/v1/inbox`, `POST .../inbox/{id}/read`), `NotificationLogController` (`GET /api/v1/notifications/logs?eventId=...`), `GlobalExceptionHandler` (RFC 9457 `ProblemDetail`).
  - Unit tests: `NotificationMessageFormatterTest`, `WsInboxNotificationServiceTest`, `SmsEmailNotificationServiceTest`.
- **Human decisions & corrections:** Supported both `/api/v1/notifications/inbox` (for UI) and `/api/v1/inbox` (from spec) on `InboxController`.
- **Verification:** `JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw -B test-compile` → BUILD SUCCESS across all 5 modules; `JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw -B -pl notification-service test` → 8/8 PASS.
- **Lessons / follow-ups:** Spring Kafka 4.2 replaces Spring Retry's `@Backoff` with `org.springframework.kafka.annotation.BackOff` (`backOff = @BackOff(...)`). Next: Phase 3 Part 3 (`audit-service` SHA-256 Hash Chain + MinIO WORM) and full Testcontainers E2E tests.

---

### 2026-12-06 — Phase 3 (Part 3) — `audit-service` (SHA-256 Hash Chain, MinIO WORM, Tamper Verifier API)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Implement `audit-service` per `docs/specs/phase-3-spec.md`: Flyway `V1` (`audit_batch_checkpoint`, `audit_batch_manifest`), Kafka batch consumer (`audit-worm-writer`, manual ack) with offset deduplication, deterministic SHA-256 Hash Chain (`hash(n) = SHA256(prevHash + canonicalJson(record))`), MinIO WORM `.jsonl` writer outside DB TX, `POST /api/v1/audit/verify` & `GET /api/v1/audit/chain`; run `./mvnw -B test-compile` and unit tests across all 4 modules with JDK 21.
- **AI output:**
  - `services/pom.xml` & `services/audit-service/pom.xml`: added AWS SDK v2 `software.amazon.awssdk:s3` (`2.31.18`), `spring-boot-starter-kafka`, `ulid-creator`.
  - `application.yml` & `V1__init_audit_schema.sql`: Kafka manual-commit batch consumer settings, MinIO WORM defaults (`finflow-audit-worm`), `audit_batch_checkpoint` & `audit_batch_manifest` tables.
  - Domain: `AuditBatchCheckpoint` (`@Version`), `AuditBatchManifest`, `AuditHashChain` (Jackson 3 `JsonMapper` with recursive lexicographical key sorting, `USE_BIG_DECIMAL_FOR_FLOATS`, `WRITE_BIGDECIMAL_AS_PLAIN`, `GENESIS_HASH`, zero-padded 20-digit offset object keys).
  - Infrastructure & Config: `AuditProperties`, `MinioS3Config` (`endpointOverride` + `pathStyleAccessEnabled(true)`), `KafkaAuditConfig` (`AckMode.MANUAL_IMMEDIATE`, batch listener), `AuditBatchCheckpointRepository` (atomic upsert), `AuditBatchManifestRepository` (`ON CONFLICT DO NOTHING`), `AuditWormStorage` + `MinioAuditWormStorage` (crash-safe `existsWithMatchingSha256` + `putBatchObject` + paginated `listObjectKeys` + `getObjectBytes`).
  - Application & API: `AuditCheckpointTxService` (short TXs only), `AuditBatchWriterService` (outside TX MinIO upload + Micrometer metrics), `AuditKafkaConsumer`, `AuditVerificationService` (detects `HASH_MISMATCH`, `PREV_HASH_MISMATCH`, `MISSING_OBJECT`, `OFFSET_GAP`, `CORRUPT_JSON`, `FILE_SHA256_MISMATCH`, `CHECKPOINT_HASH_MISMATCH`), `AuditController` (`POST /api/v1/audit/verify`, `GET /api/v1/audit/chain`), `GlobalExceptionHandler`.
  - Unit tests: `AuditHashChainTest`, `AuditWriterAndVerifierTest` (dedupe, 1-byte tamper detection, deleted batch file detection).
- **Human decisions & corrections:** Used AWS SDK v2 S3 client with path-style access for MinIO WORM and enabled `USE_BIG_DECIMAL_FOR_FLOATS` + `WRITE_BIGDECIMAL_AS_PLAIN` so exact money decimal scales are preserved in canonical JSON.
- **Verification:** `JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw -B test-compile test` → **BUILD SUCCESS** across all 4 services (`mock-core-esb`: 5/5, `payment-service`: 56/56, `notification-service`: 8/8, `audit-service`: 5/5; total 74/74 PASS).
- **Lessons / follow-ups:** Enabling `USE_BIG_DECIMAL_FOR_FLOATS` on Jackson 3 `JsonMapper` is essential for deterministic financial canonical JSON so `1500000.00` is not collapsed to `1500000.0`. Next: full Testcontainers E2E tests (Kafka + MinIO + PostgreSQL 16) and `security-auditor` review for Phase 3.


---

### 2026-12-06 — Phase 3 (Audit & QA) — Security Audit + Real Testcontainers (Postgres + Kafka + MinIO) Integration Tests
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Perform static code & security review of Phase 3 across all 4 services (Outbox Relay `@Transactional` boundary, `notification-service` 2 consumer groups + `UNIQUE(event_id, channel)`, `audit-service` deterministic SHA-256 hash chain + PII masking in JSONL), write real Testcontainers integration tests (PostgreSQL 16 + Apache Kafka 3.8.0 + MinIO) covering Outbox→Kafka E2E, Notification Idempotency & DLT, Audit Hash Chain & 1-byte tamper detection, and EOD Reconciliation, then run full `./mvnw -B verify` on JDK 21.
- **AI output:**
  - Static Audit Report: **0 Critical / 0 High** findings (blocking completion = none), 2 Medium findings (Postgres `UPDATE ... RETURNING` ordering in `OutboxRelayService`; defense-in-depth PII sanitization inside `AuditBatchWriterService` before WORM persistence), and 4 Low findings (loop break on `InterruptedException` in `OutboxRelayService`, configurable WebSocket CORS origins, feature-flagging `X-Simulate-Failure` header, `topic` regex validation in `AuditController`).
  - Added `org.testcontainers:testcontainers-kafka` (test scope) to `services/pom.xml`.
  - Created 3 real Testcontainers integration test suites:
    - `services/payment-service/src/test/java/io/finflow/payment/e2e/Phase3OutboxAndReconIT.java` (2 ITs: Outbox → Kafka E2E with `traceId`/`traceparent` + masked payloads; EOD Reconciliation matched + `MISSING_IN_PAYMENT` + `AMOUNT_MISMATCH` + idempotent re-run).
    - `services/notification-service/src/test/java/io/finflow/notification/NotificationKafkaIT.java` (2 ITs: duplicate event dedupe in `user_inbox` & `notification_log`; permanent SMS failure routed to `transfer.events-sms-dlt` while `noti-ws-inbox` still succeeds).
    - `services/audit-service/src/test/java/io/finflow/audit/AuditMinioHashChainIT.java` (1 IT: 5 events written to real MinIO -> `POST /api/v1/audit/verify` `VALID` -> 1-char tamper in MinIO JSONL -> `TAMPERED` with exact `HASH_MISMATCH` objectKey/lineNumber/offset).
- **Human decisions & corrections:** Approved fixing all 2 Medium and 4 Low findings immediately before closing Phase 3:
  - `OutboxRelayService.java`: sorted claimed batch in-memory by `(createdAt ASC, id ASC)` before Kafka publish and added `break` on `InterruptedException` (+ unit test in `OutboxRelayServiceTest`).
  - `AuditBatchWriterService.java`: added recursive defense-in-depth PII account masking (`sanitizePiiNode`) prior to hash-chain calculation and MinIO WORM persistence (+ unit test in `AuditWriterAndVerifierTest`).
  - `AuditController.java`: enforced `^[a-zA-Z0-9._-]+$` + no `..` validation on `topic` query param.
  - `WebSocketConfig.java` / `NotificationProperties.java` / `MockSmsEmailGateway.java` / `notification-service/application.yml`: externalized WebSocket CORS origins (`WS_ALLOWED_ORIGIN_PATTERNS`) and gated `X-Simulate-Failure` header behind `finflow.notification.chaos-header-enabled` (default `false`).
- **Verification:** `cd services && JAVA_HOME=/Users/macbook/Library/Java/JavaVirtualMachines/ms-21.0.12.1/Contents/Home ./mvnw -B verify` → **BUILD SUCCESS** in 1m 22s across all 5 modules (**120 total tests**: 76 unit tests + 44 Testcontainers ITs, 0 failures, 0 errors, 0 skipped).
- **Lessons / follow-ups:** Phase 3 is completely clean (0 open findings) and verified on real PostgreSQL 16, Redis 7, Apache Kafka 3.8.0, and MinIO Testcontainers. Ready to proceed to Phase 4 when confirmed.


---

### 2026-12-06 — Phase 4 Prep — Frontend Taste Skill (`.agent/skills/frontend-taste/SKILL.md`)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Clone `https://github.com/leonxlnx/taste-skill` and `https://github.com/heydamir/unslop`, extract their anti-slop frontend craft principles, and synthesize them with FinFlow Engine's High-Density Fintech Ops Console rules into `.agent/skills/frontend-taste/SKILL.md`.
- **AI output:**
  - Created `.agent/skills/frontend-taste/SKILL.md` combining distilled rules from `leonxlnx/taste-skill` (tasteskill 2.5) and `heydamir/unslop` (CC BY 4.0 credit preserved) with FinFlow Engine's High-Density Fintech Ops Console rules (zero AI slop/gradients/glows/emojis, `font-mono tabular-nums` for amounts & latencies, monospace + 1-click Copy for `transferId`/`Idempotency-Key`/`traceId`/`SHA-256 Hash`, strict semantic status colors, crisp 1px hairline borders, 4px grid, and pre-ship checklist).
- **Human decisions & corrections:** N/A (skill creation for Phase 4 frontend work).
- **Verification:** Cloned both repositories to scratch, inspected `SKILL.md` and key references (`signs.md`, `gate.md`), verified alignment with `.agent/rules/03-frontend-fintech-ui.md` and project skill frontmatter format.
- **Lessons / follow-ups:** Ready to apply `frontend-taste` when implementing Phase 4 Next.js Fintech Command Center screens.


---

### 2026-12-06 — Phase 4 — Specification (Fintech Command Center UI, k6 Load Tests & Live Demo Runbook)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Write the detailed Phase 4 specification in `docs/specs/phase-4-spec.md` covering (1) Fintech Command Center (React/Vite/TypeScript, Vite proxy + dev CORS for 4 services + WebSocket, 4 tabs adhering to `.agent/skills/frontend-taste/SKILL.md`), (2) `load-tests/` k6 load/idempotency/chaos test suite with strict SLO thresholds, and (3) `Makefile` Live Demo Runbook with JDK 21 support. No code written.
- **AI output:**
  - `docs/specs/phase-4-spec.md`: Complete Phase 4 architectural & UI spec (Vite proxy table, dev CORS, 2 optional read-only ops endpoints, 4-tab High-Density Fintech Ops Console layout & API wiring, 2 Mermaid sequence diagrams, failure-mode matrix, 3 k6 scenarios with `p99`/error-rate/balance-conservation thresholds, `Makefile` `demo-up`/`demo-down`/`load-*` runbook, 8 Given/When/Then acceptance tests, and 4 Open Questions including Next.js vs React/Vite stack confirmation).
- **Human decisions & corrections:** Pending user review & approval.
- **Verification:** Cross-checked every backend endpoint, DTO field, WebSocket destination, and Resilience4j bean directly against `services/*/src/main/java` and `docs/specs/phase-{1,2,3}-spec.md`.
- **Lessons / follow-ups:** Confirm the 4 Open Questions (replacing Phase 0 Next.js skeleton with React/Vite, adding `GET /api/v1/resilience/status` + `GET /api/v1/transfers`, `load-tests/` folder name, and 3-part rollout) before writing code.


---

### 2026-12-06 — Phase 4 (Part 1) — Fintech Command Center UI (React 19 + Vite + TypeScript + Tailwind v4) & Backend CORS/Read-Only Ops Endpoints
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Implement the complete 4-tab Fintech Command Center frontend (`frontend/`) per `docs/specs/phase-4-spec.md`, `.agent/skills/frontend-taste/SKILL.md`, and `.agent/rules/*` with React + Vite + TypeScript, Vite proxy + backend CORS for all 4 services and WebSocket `/ws`, and verify `npm run typecheck`, `npm run lint`, and `npm run build` with 0 errors.
- **AI output:**
  - **Backend CORS & Read-Only Ops Additions (zero money-path impact):**
    - Added `CorsConfig` (`WebMvcConfigurer` with explicit origin allow-list `${finflow.cors.allowed-origins:http://localhost:3000,http://localhost:5173}`) to all 4 services (`payment-service`, `mock-core-esb`, `notification-service`, `audit-service`).
    - Added `GET /api/v1/resilience/status` (`ResilienceStatusController`, `ResilienceStatusResponse`) and `GET /api/v1/transfers?page=&size=` (`TransferController`, `TransferQueryService`, `TransferPageResponse`) in `payment-service`.
  - **Fintech Command Center (`frontend/` — React 19 + Vite 6 + TypeScript strict + Tailwind CSS v4):**
    - `vite.config.ts`: single-origin dev proxy on port `3000` routing all 4 services (`8081–8084`), native STOMP WebSocket `/ws`, and `/ops/{payment,core,notification,audit}/actuator`.
    - Core layer: `src/types/api.ts`, `src/lib/format.ts` (string-safe VND `Intl.NumberFormat`, BigInt `> 50M` check, account masking `****1234`), `src/lib/trace.ts` (UUID v4 + W3C `traceparent`), `src/lib/api/{http,paymentApi,coreApi,notificationApi,auditApi,xrayAggregator}.ts`, `src/lib/ws/useNotificationSocket.ts` (STOMP `/ws` + auto-reconnect + inbox re-hydration).
    - Shared primitives: `CopyableId` (`font-mono` + 1-click Copy with emerald `Check` feedback), `StatusBadge` (strict green/amber/red/zinc semantic tokens + `lucide-react` icons), `ProblemBanner` (RFC 9457 `ProblemDetail` + live `Retry-After` countdown), `ServiceHealthBar` (live 4-service status + global Chaos banner).
    - **Tab 1 (`TransferStudioTab`):** Core Accounts Strip, Synchronous Transfer Form (`Idempotency-Key` once per intent), **"Fire 5x Duplicate Requests"** parallel storm bench + results table, Live STOMP WebSocket Inbox, and Maker-Checker Queue (`> 50M VND`, Maker/Checker role switcher + editable Actor ID for SoD testing).
    - **Tab 2 (`ChaosResilienceTab`):** `mock-core-esb` Chaos Controller (`NORMAL`, `HIGH_LATENCY`, `TIMEOUT_AFTER_DEBIT`, `CORE_DOWN` + `delayMs` presets), live 2s Resilience4j Circuit Breaker & Bulkhead telemetry, Reconciler Run-Once, Outbox Relay Once, and Manual Review Escalation Queue.
    - **Tab 3 (`TransactionXRayTab`):** `transferId` lookup + recent transfers quick-picker + 2s auto-refresh + 6-stage cross-service correlation timeline (`TX1`, `ESB Call`, `TX2/Reconciler`, `Outbox`, `Notification`, `Audit WORM Hash Chain`).
    - **Tab 4 (`AuditEodTab`):** Audit WORM Hash Chain viewer + `Run Integrity Check` (`VALID` green / `TAMPERED` red error table) + EOD T+0 Reconciliation trigger & `recon_exception` workflow table.
- **Human decisions & corrections:** Replaced Phase 0 Next.js skeleton with React 19 + Vite 6 + TypeScript + Tailwind v4 on port `:3000` per user request.
- **Verification:**
  - `cd frontend && npm run typecheck && npm run lint && npm run build` → **0 errors** (Vite production bundle built in 989ms).
  - `JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw -B test-compile` → **BUILD SUCCESS** across all 5 Maven modules in 5.95s.
- **Lessons / follow-ups:** Ready for Phase 4 Part 2 (`load-tests/` k6 suite) and Part 3 (`Makefile` Live Demo Runbook).


---

### 2026-12-06 — Phase 4 (Parts 2 & 3) — k6 Load & Resilience Test Suite (`load-tests/`) & Live Demo Runbook (`Makefile`)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Implement the k6 Load & Resilience Test Suite in `load-tests/` (`01-happy-path.js`, `02-idempotency-storm.js`, `03-chaos-resilience.js` + `lib/`) and update `Makefile` with automatic JDK 21 resolution, service runners (`run-mock-core`, `run-payment`, `run-notification`, `run-audit`, `run-frontend`), Live Demo Runbook (`demo-up`, `demo-down`, `demo-logs`, `health`), and `load-test` / `load-*` targets per `docs/specs/phase-4-spec.md`.
- **AI output:**
  - `load-tests/lib/config.js` & `load-tests/lib/helpers.js`: offline `k6/crypto` UUID v4 & W3C `traceparent` generators, Chaos config helper, exact integer minor-unit balance conservation helpers (zero float drift), and Reconciler manual trigger helper.
  - `load-tests/01-happy-path.js`: `0 → 30 VUs` ramping benchmark (`p95 < 250ms`, `p99 < 500ms`, `rate < 0.01`, `checks > 0.99`) with `setup()`/`teardown()` Core total balance conservation assertion.
  - `load-tests/02-idempotency-storm.js`: `20 VUs × 10 waves` (`200` concurrent requests over `10` shared `Idempotency-Key`s) enforcing `p99 < 800ms`, `unexpected_status_rate == 0` (only `200`/`409`), and exact `10 × 50,000 VND` debit delta (`zero_duplicate_debit_check == 1`).
  - `load-tests/03-chaos-resilience.js`: 4-phase orchestrated chaos scenario (`HIGH_LATENCY 1200ms` → `TIMEOUT_AFTER_DEBIT 4500ms` asserting `202 PENDING_VERIFY` → `CORE_DOWN` Circuit Breaker `OPEN` fail-fast `p95 < 100ms` / `503 + Retry-After` → `teardown` `NORMAL` + 3× Reconciler recovery + balance conservation).
  - `Makefile` & `.gitignore`: hardened `JDK21_HOME` auto-resolution, `run-mock-core`/`run-payment`/`run-notification`/`run-audit`/`run-frontend`, `demo-up`/`demo-down`/`demo-logs`, extended `health` (`8081–8084` + `:3000`), `load-happy`/`load-idem`/`load-chaos`/`load-all`/`load-test`, and `.demo/` + `load-tests/results/` ignored in `.gitignore`.
- **Human decisions & corrections:** N/A (implemented per `docs/specs/phase-4-spec.md`).
- **Verification:**
  - `node --input-type=module --check` on all 5 files under `load-tests/` → **SYNTAX OK** (all 5 pass).
  - `make help && make java-version` → cleanly resolved `OpenJDK 21.0.12.1` (`/Users/macbook/Library/Java/JavaVirtualMachines/ms-21.0.12.1/Contents/Home`).
- **Lessons / follow-ups:** `k6` CLI is not currently installed on this machine (`brew install k6` to run `make load-test` against a live `make demo-up` stack).


---

### 2026-12-06 — Phase 4 (UI Redesign) — Commercial Fintech SaaS Light Mode (Stripe / Mercury Aesthetic)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Redesign the entire `frontend/` UI into a Commercial Fintech SaaS Light Mode (`#F8FAFC` canvas, `#FFFFFF` `rounded-xl` cards with `#E2E8F0` borders & `shadow-sm`, Royal Blue `#2563EB` primary accent, 240px fixed Left Sidebar with 4-microservice health cluster at footer, Top Header with page title and User/Maker/Checker role switcher, 4 KPI cards at top of Tab 1, friendly business labels, generous `p-6` padding, `h-10` inputs, and rich empty states) while preserving 100% of API, WebSocket STOMP, and 4-tab logic.
- **AI output:**
  - Updated `frontend/index.html`, `frontend/src/index.css` (`Plus Jakarta Sans` + `Inter` + `JetBrains Mono`, Light Mode `#F8FAFC` canvas), and `frontend/src/lib/format.ts` (`sumAmountsVnd` using exact BigInt minor units for Total System Balance KPI).
  - Redesigned `frontend/src/App.tsx`: 240px fixed Left Sidebar with brand mark, 4 navigation items, and bottom `ServiceHealthBar` 4-service status cluster; Top Header with dynamic page title/subtitle and global `User` / `Maker` / `Checker` role switcher + editable actor ID synced across Transfer, Live Inbox, and Approval Queue.
  - Redesigned shared primitives (`CopyableId`, `StatusBadge` with soft `#ECFDF5/#059669`, `#FFFBEB/#D97706`, `#FEF2F2/#DC2626` badges, `ProblemBanner`, `ServiceHealthBar`) and all 4 tabs (`TransferStudioTab` + 4 KPI cards, `ChaosResilienceTab`, `TransactionXRayTab`, `AuditEodTab`).
- **Human decisions & corrections:** Shifted from dark ops-terminal theme to Commercial Fintech SaaS Light Mode per user direction while retaining `tabular-nums`, monospace + 1-click Copy for IDs/hashes, and zero API/WS regressions.
- **Verification:** `cd frontend && npm run typecheck && npm run lint && npm run build` → **0 errors** (built in 1.01s).
- **Lessons / follow-ups:** Ready for live visual walkthrough via `make demo-up && make run-frontend`.


---

### 2026-12-07 — Final Phase — Production Readiness & Portfolio Packaging (CI, README, Hygiene)
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Finalize FinFlow Engine for portfolio presentation and CI readiness: add GitHub Actions CI (`.github/workflows/ci.yml`), write a concise Senior/Mid Backend portfolio root `README.md`, and audit `.gitignore` / tracked artifacts / hardcoded secrets.
- **AI output:**
  - `.github/workflows/ci.yml`: automated CI on `push` / `pull_request` to `main` (plus `workflow_dispatch`, least-privilege `contents: read`, concurrency cancellation) with `backend-verify` (Temurin JDK 21, Maven cache, `cd services && ./mvnw -B verify`, test report upload on failure) and `frontend-build` (Node 20, npm cache, `npm ci`, `npm run lint`, `npm run typecheck`, `npm run build`).
  - `README.md`: rewritten at portfolio standard with a Two-Plane Architecture Mermaid diagram (`payment-service`, `mock-core-esb`, `notification-service`, `audit-service`, Postgres, Redis, Kafka, MinIO), 8 Fintech Invariants → Test Harness verification matrix, 3-step Live Demo runbook (`make demo-up`, `make run-frontend`, `make load-test`), and links to `docs/FinFlow Engine — Engineering Playbook.pdf`, `docs/AI_COLLABORATION_LOG.md`, and `docs/specs/`.
  - `.gitignore` & `frontend/.gitignore`: added `dist/`, `logs/`, `*.pid`, `*.tmp`; untracked accidentally committed `frontend/dist/` build artifacts via `git rm -r --cached frontend/dist`.
- **Human decisions & corrections:** Kept existing tracked filename `docs/FinFlow Engine — Engineering Playbook.pdf` intact and URL-encoded the link in `README.md` so it resolves cleanly on GitHub.
- **Verification:**
  - `ruby -ryaml -e "YAML.load_file('.github/workflows/ci.yml')"` → valid YAML.
  - `cd frontend && npm run lint && npm run typecheck && npm run build` → 0 errors.
  - Secret & tracked-artifact audit → zero real secrets/credentials hardcoded (all `application.yml` passwords use `${ENV_VAR:local_dev_default}`), zero `.demo/`, `target/`, `node_modules/`, `dist/`, `.DS_Store`, or `.log` files tracked in git.
- **Lessons / follow-ups:** Repo is ready for commit/push to GitHub `main` to trigger the first CI run.

---

### 2026-12-07 — Phase 4 UX Polish — Guided Demo Playbook, Balance Delta & Interview Documentation
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Upgrade the Treasury Operations Console to be immediately understandable for HR and technical interviewers without losing engineering rigor: add a 5-scenario Guided Demo Playbook drawer (navigates and pre-fills sample data without auto-executing), add Before/After Balance Delta verification on the 5x Duplicate Storm, add business-domain guidance for HTTP `200 Replayed` / `202` / `403` / `409` / `422` / `503` responses (all English UI), refresh `README.md` (English), and create `docs/DEMO_GUIDE.md` (Vietnamese).
- **AI output:**
  - `frontend/src/lib/demoScenarios.ts` & `frontend/src/components/shared/DemoPlaybookDrawer.tsx`: 5 guided banking scenarios with business rules, step checklists, expected outcomes, and 1-click preset loading.
  - `frontend/src/components/transfer/TransferFormPanel.tsx` & `frontend/src/lib/format.ts`: Exact `BigInt` Before/After source account balance snapshot and delta badge (`Verified: Core debited exactly once`) on `Fire 5x Duplicate Requests`, plus business guidance for `200 Replayed` and `202 PENDING_VERIFY`.
  - `frontend/src/components/shared/ProblemBanner.tsx`: Business-domain explanations for `403 MAKER_CHECKER_SAME_USER`, `409 IDEMPOTENCY_IN_PROGRESS`, `422 APPROVAL_REQUIRED` / `IDEMPOTENCY_KEY_REUSED`, and `503` Circuit Breaker / Bulkhead fail-fast.
  - `frontend/src/App.tsx`, `TransferStudioTab.tsx`, `MakerCheckerPanel.tsx`, `ChaosResilienceTab.tsx`, `ChaosControlPanel.tsx`: Wired `Demo Playbook` button in top header and preset propagation.
  - `README.md` (English executive overview + business-to-technical mapping + 5-minute playbook summary) and `docs/DEMO_GUIDE.md` (Vietnamese 5-minute interview live demo script + Q&A).
- **Human decisions & corrections:** Kept UI and `README.md` consistently in English and `docs/DEMO_GUIDE.md` in Vietnamese; ensured playbook scenarios only navigate & pre-fill so the user triggers every action manually.
- **Verification:** `cd frontend && npm run typecheck && npm run lint && npm run build` → 0 TypeScript errors, 0 ESLint errors/warnings, production build succeeded in 981 ms.
- **Lessons / follow-ups:** Keeping `DEMO_SCENARIOS` constants in `lib/demoScenarios.ts` separates data from React components and keeps `react-refresh/only-export-components` clean.


---

### 2026-12-07 — Cloud Deployment Packaging — Oracle Cloud (OCI) Always Free ARM64
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Prepare full-stack production containerization (`Dockerfile`s, Nginx reverse proxy, `docker-compose.prod.yml`) and a step-by-step deployment guide for Oracle Cloud (OCI) Always Free (`VM.Standard.A1.Flex` ARM64, HTTP `:80` via Public IP).
- **AI output:**
  - `services/Dockerfile` & `services/.dockerignore`: multi-stage ARM64/AMD64 Temurin JDK/JRE 21 Dockerfile parameterized by `SERVICE_MODULE` (`mock-core-esb`, `payment-service`, `notification-service`, `audit-service`) with non-root user `finflow`.
  - `frontend/Dockerfile`, `frontend/nginx.conf`, `frontend/.dockerignore`: multi-stage Node 20 → Nginx 1.27 Alpine reverse proxy mirroring all `vite.config.ts` REST, STOMP WebSocket (`/ws`), and Actuator (`/ops/*/actuator`) routes on `:80`.
  - `infra/prometheus/prometheus.prod.yml`: container-network Prometheus scrape targets for all 4 Spring Boot services.
  - `docker-compose.prod.yml` & `Makefile` (`prod-up`, `prod-down`, `prod-ps`, `prod-logs`): full-stack production compose exposing only `:80` publicly and binding Ops UIs (Grafana, Prometheus, Kafka UI, MinIO Console) to `127.0.0.1` for SSH-tunnel access.
  - `docs/DEPLOY_OCI.md` & `README.md` link: complete OCI Always Free guide covering Ampere A1 VM sizing, VCN Security List + Ubuntu `iptables`, Docker setup, randomized `.env` generation, and SSH tunneling.
- **Verification:** `docker compose -f docker-compose.prod.yml --env-file .env.example config --quiet` → **VALID**.


---

### 2026-12-07 — Cloud Deployment Upgrade — Split Frontend (Cloudflare Pages/Vercel) + Caddy Auto-HTTPS + `-Xmx384m` + Observability Profile
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Upgrade production deployment to split `frontend/` onto Cloudflare Pages/Vercel (via `VITE_API_BASE_URL`) and run all 4 Java 21 services + infra behind Caddy (automatic Let's Encrypt HTTPS + CORS) on OCI Always Free, with `-Xmx384m` per JVM and optional `--profile observability` for Prometheus/Grafana/Kafka UI.
- **AI output:**
  - `frontend/src/lib/api/baseUrl.ts` + updates to `http.ts`, `ServiceHealthBar.tsx`, `useNotificationSocket.ts`, `frontend/.env.example`: resolve REST and STOMP `wss://` URLs via `VITE_API_BASE_URL` (falling back to relative paths / Vite proxy in local dev).
  - `infra/caddy/Caddyfile`: auto-HTTPS for `{$API_DOMAIN::80}`, CORS + `OPTIONS` preflight + `Access-Control-Expose-Headers` (`X-Trace-Id`, `traceparent`, `X-Idempotent-Replayed`, `Retry-After`), WebSocket `/ws*`, and all 4 service/actuator routes.
  - `docker-compose.prod.yml` & `Makefile`: replaced public Nginx frontend with `caddy:2.9-alpine` (`80`/`443`), enforced `JAVA_OPTS="-Xms128m -Xmx384m ..."` + `mem_limit: 576m` on all 4 Spring Boot services, gated `prometheus`/`grafana`/`kafka-ui` under `profiles: ["observability"]` (`make prod-up` vs `make prod-up-obs`).
  - `docs/DEPLOY_OCI.md` & `README.md`: rewritten step-by-step guide covering OCI Ampere A1 VM, DuckDNS / custom domain, ports `80` & `443`, Caddy HTTPS backend deploy, and Cloudflare Pages / Vercel frontend deploy.
- **Verification:**
  - `cd frontend && npm run lint && npm run typecheck && npm run build` → **0 errors**.
  - `docker compose -f docker-compose.prod.yml --env-file .env.example config --quiet` (default & `--profile observability`) → **VALID**.


---

### 2026-12-08 — Frontend Full Redesign — Obsidian Spatial Dark + WebGL 3D Live Topology + Custom 3D Brand Favicon
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Fix Caddy CORS preflight/Origin issue (`infra/caddy/Caddyfile`), generate and wire a custom FinFlow 3D brand favicon + sidebar emblem, and redesign the entire `frontend/` UI into an Obsidian Spatial Dark experience featuring an interactive Three.js 3D Live Two-Plane Topology and 3D perspective tactile account vault cards while preserving 100% of API/STOMP functionality, `tabular-nums`, and 1-click Copy identifiers.
- **AI output:**
  - `infra/caddy/Caddyfile`: fixed `OPTIONS` preflight handling in its own sibling `handle @preflight` block (`204`) and stripped upstream `Origin` (`header_up -Origin`) after Caddy CORS enforcement so Spring MVC `DefaultCorsProcessor` does not reject cross-origin Vercel requests with `403`.
  - `frontend/public/finflow-icon.png`, `frontend/public/favicon-32x32.png`, `frontend/public/favicon.svg`, `frontend/index.html`: generated custom 3D isometric titanium/emerald Two-Plane emblem and wired browser tab favicons + Apple touch icon + sidebar header mark.
  - `frontend/src/components/spatial/Architecture3DStage.tsx`: WebGL Three.js real-time 3D Isometric Two-Plane Architecture stage (`Redis Lock`, `payment-service`, `mock-core-esb`, `Kafka KRaft`, `notification-service`, `audit-service`) driven by live `/chaos/config` and `/api/v1/resilience/status` telemetry, featuring animated packet flows, pointer-responsive camera parallax, and a 3D red Circuit Breaker shield that deflects packets fail-fast when `CORE_DOWN` / `OPEN`.
  - `frontend/src/components/transfer/CoreAccountsStrip.tsx` & all 4 tabs (`App.tsx`, `TransferStudioTab`, `TransferFormPanel`, `LiveInboxPanel`, `MakerCheckerPanel`, `ChaosControlPanel`, `CircuitBreakerPanel`, `RecoveryOpsPanel`, `TransactionXRayTab`, `AuditVerifierPanel`, `EodReconciliationPanel`, and shared primitives): cohesive `#09090b` / `#111115` Obsidian Dark theme with 1px zinc hairlines, strict semantic emerald/amber/red signals, and 3D perspective tilt Vault Cards (`SpatialVaultCard`) with table toggle.
- **Verification:**
  - `grep` audit → zero leftover light-mode classes in `frontend/src/`.
  - `cd frontend && npm run lint && npm run typecheck && npm run build` → **0 errors**.


---

### 2026-12-10 — Frontend Responsive & Mobile Polish
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Audit and update `frontend/` to handle mobile and responsive viewports cleanly across the app shell, 3D WebGL stage, and all 4 console tabs.
- **AI output:**
  - `frontend/src/App.tsx`: Converted the fixed `244px` left sidebar to desktop-only (`lg:flex` / `lg:pl-[244px]`), added a mobile/tablet slide-over navigation drawer (`< lg`) with `ServiceHealthBar`, added a sticky mobile bottom 4-tab bar (`lg:hidden`), made the sticky top header responsive (`flex-col` on `< lg` with compact Playbook trigger, wrapping role switcher & actor ID), and guarded root horizontal overflow (`overflow-x-clip`).
  - `frontend/src/components/spatial/Architecture3DStage.tsx`: Added aspect-ratio-aware camera framing (`getAspectScale`), reduced minimum resize width to `220px`, added `touch-pan-y` for mobile page scrolling, hid sublabels on `< sm` to avoid HUD overlap, and rendered the plane legend as a clean static footer bar below the canvas on `< md`.
  - `frontend/src/components/shared/CopyableId.tsx` & `DemoPlaybookDrawer.tsx`: Prevented long full UUIDs (`Idempotency-Key`) from overflowing narrow screens (`max-w-full min-w-0 truncate`) and adjusted drawer padding/button widths on mobile.
  - Updated all feature panels (`TransferStudioTab`, `TransferFormPanel`, `CoreAccountsStrip`, `LiveInboxPanel`, `MakerCheckerPanel`, `ChaosResilienceTab`, `ChaosControlPanel`, `CircuitBreakerPanel`, `RecoveryOpsPanel`, `TransactionXRayTab`, `AuditEodTab`, `AuditVerifierPanel`, `EodReconciliationPanel`) for mobile spacing, `flex-wrap`, 1-col mobile form/summary grids, full-width mobile CTAs, and `whitespace-nowrap` horizontal scroll tables.
- **Human decisions & corrections:** Preserved the desktop Obsidian Spatial Dark 244px sidebar layout (`lg:`+) while making `< 1024px` viewports fully usable.
- **Verification:** `cd frontend && npm run typecheck && npm run lint && npm run build` → **0 errors** (Vite production build succeeded in 1.50s).


---

### 2026-12-11 — Railway-Inspired Canvas & Workspace Redesign
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Completely redesign `frontend/` to match Railway.com's visual identity (dotted dark canvas, top project/environment bar with underline tabs, interactive architecture canvas with service cards and protocol pills, `⌘K` "What do you need?" command palette, floating bottom dock, and `Activity` cluster popover) while preserving 100% of FinFlow banking functionality and mobile responsiveness.
- **AI output:**
  - `frontend/index.html` & `frontend/src/index.css`: Added `Newsreader` editorial display font + Railway `#110f1a` / `#181622` / `#2b283b` surface tokens and `.railway-dot-canvas` / `.railway-sub-dots` backgrounds.
  - `frontend/src/components/spatial/RailwayTopologyCanvas.tsx`: Interactive Railway-style 2-plane architecture canvas (`Sync Money Plane` and `Async Event Plane` group containers, service node cards with live status lines, inline `[HTTP:8082 | ACID | CLOSED]` / `[Breaker OPEN | 503]` protocol pill, zoom/grid/Sync/Create controls, and `2D Canvas` / `3D` view switcher).
  - `frontend/src/components/shared/CommandPaletteModal.tsx`: `⌘K` / `+ Create` `"What do you need?"` command palette for instant navigation, role switching, and playbook access.
  - `frontend/src/App.tsx`: Full-width Railway workspace shell with top cluster status strip, `finflow-engine / role` breadcrumb header, underline tabs (`Architecture`, `Transfers`, `Chaos`, `X-Ray`, `Audit & EOD`), editorial hero on `Architecture`, floating bottom dock (`md+`), mobile 5-tab bottom bar (`< md`), and bottom-right `Activity` cluster health popover.
  - Restyled all feature panels (`Transfer*`, `Chaos*`, `TransactionXRayTab`, `Audit*`, `DemoPlaybookDrawer`, `CopyableId`, `ServiceHealthBar`) to the unified Railway dark palette and `#7c3aed` primary CTA buttons while preserving strict semantic emerald/amber/red status signals and `tabular-nums`.
- **Verification:** `cd frontend && npm run typecheck && npm run lint && npm run build` → **0 errors** (`vite build` succeeded in 1.50s).


---

### 2026-12-11 — Railway-Inspired Scroll Choreography & Motion Polish
- **Agent / model:** Google Antigravity (Gemini)
- **Prompt / goal:** Design and implement Railway.app-inspired scroll-triggered reveals, continuous scroll rail linkage, subtle lighting/depth, and micro-interactions across `frontend/` without breaking layout, responsiveness, or performance.
- **AI output:**
  - `frontend/src/index.css`: Added GPU-composited animations (`railwayTabEnter`, `railwayStreamX`, `railwayStreamY`), `.railway-spotlight` radial hover sheen, smooth scroll, and `prefers-reduced-motion: reduce` guards.
  - `frontend/src/components/motion/ScrollReveal.tsx`: Lightweight `IntersectionObserver` reveal wrapper with configurable stagger delays (`delayMs`) and `cubic-bezier(0.22, 1, 0.36, 1)` motion.
  - `frontend/src/components/motion/RailwayScrollRail.tsx`: Top `ScrollProgressHairline` (`requestAnimationFrame` + `scaleX`) and desktop vertical `RailwayRailTrack` + `RailwayRailStation` spine with a scroll-driven capsule and illuminated station rings.
  - `frontend/src/components/motion/SpotlightCard.tsx`: Zero-re-render mouse-tracked spotlight depth card (`e.pointerType === 'mouse'`).
  - `frontend/src/components/spatial/RailwayTopologyCanvas.tsx`: Added live animated particle conduits along service connectors (adapting speed/color to `NORMAL`, `HIGH_LATENCY`, `CORE_DOWN` / `OPEN` Breaker) and pointer spotlight on service nodes.
  - `frontend/src/App.tsx` & all 4 feature tabs (`TransferStudioTab`, `ChaosResilienceTab`, `TransactionXRayTab`, `AuditEodTab`): Added rhythmic staggered `ScrollReveal`, `RailwayRailTrack` 3-station Architecture narrative (including a live `payment-service ↔ mock-core-esb` connection card inspired by Railway's Networking showcase), and `.railway-tab-enter` transitions.
- **Verification:** `cd frontend && npm run typecheck && npm run lint && npm run build` → **0 errors** (`vite build` succeeded in 1.50s); Vite dev server active on `:3000`.
