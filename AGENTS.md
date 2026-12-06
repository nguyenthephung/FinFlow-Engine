# AGENTS.md — FinFlow Engine

Entry point for AI coding agents (Antigravity, Cursor, Claude Code, Codex).

- **Master spec (single source of truth):** `docs/specs/00-master-blueprint.md`
- **Rules:** `.agent/rules/` — `01-architecture-principles.md` (always on), `02-spring-boot-conventions.md`
  (backend), `03-frontend-fintech-ui.md` (frontend).
- **Skills:** `.agent/skills/{spec-architect,backend-implementer,chaos-qa-engineer,security-auditor}/SKILL.md`
- **Log every significant AI-assisted change** in `docs/AI_COLLABORATION_LOG.md`.

## Workflow per phase
1. `spec-architect` → write/approve spec in `docs/specs/`.
2. `backend-implementer` / frontend work → code + tests.
3. `chaos-qa-engineer` → fault injection & invariants.
4. `security-auditor` → review; Critical/High findings block completion.
5. Stop and confirm with the user before starting the next phase.

## Commands
```bash
make infra-up          # start Postgres, Redis, Kafka, Kafka UI, MinIO, Prometheus, Grafana
make build             # build + test all Java services (needs Docker for Testcontainers)
make run-payment       # run one service (also: run-core, run-notification, run-audit)
make fe-dev            # Next.js dev server on :3000
make health            # curl every /actuator/health
```
