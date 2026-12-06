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
