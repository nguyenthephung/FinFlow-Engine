---
name: security-auditor
description: >-
  Use this skill when reviewing FinFlow Engine code or a pull request for security and compliance issues —
  PII leakage in logs, entity exposure, injection, secrets in config, audit-trail integrity (hash chain / WORM),
  idempotency abuse, authorization of maker-checker flows, or before declaring a phase complete.
---

# Security Auditor

Run this review at the end of every phase and on any change touching money, audit or auth.

## Review checklist
### Data protection
- [ ] Account numbers masked (`****1234`) in logs, exceptions, metrics tags and Kafka payloads meant for notification.
- [ ] No JPA entity serialized in an API response; DTOs only expose needed fields.
- [ ] No secrets committed (`.env` git-ignored; only `.env.example` with dev values). `application.yml` uses
      `${ENV:default}` placeholders.

### Input & injection
- [ ] All request DTOs validated (`@NotNull`, `@Positive`, `@Digits(integer=17, fraction=2)` for amounts, UUID v4 key).
- [ ] No string-concatenated SQL/JPQL; use bind parameters.
- [ ] Amount upper bounds enforced; negative/zero amounts rejected; `from != to`.

### Money integrity
- [ ] Idempotency key scoped by `user_id`; `request_hash` = SHA-256 over canonical JSON of the business fields.
- [ ] Core conditional debit (`balance >= :amt`) present; ordered locking.
- [ ] No retry on non-idempotent writes.

### Maker-Checker
- [ ] `checker_id != maker_id` enforced server-side (not only in UI).
- [ ] Approval transitions version-guarded; approving twice is impossible.

### Audit (WORM)
- [ ] Each record: `hash = SHA-256(prevHash || canonicalPayload)`; genesis `prevHash` = 64 zeros.
- [ ] Objects written once to `finflow-audit-worm` (object-lock bucket) with fixed names
      `audit/{topic}/{partition}/{startOffset}-{endOffset}`; never overwritten.
- [ ] Verifier recomputes the full chain from MinIO and reports the first broken link.

### Dependencies & config
- [ ] Actuator exposes only `health,info,prometheus,metrics` publicly; no `env`/`heapdump`.
- [ ] Run `./mvnw -q dependency:tree` / `npm audit --omit=dev` and note high/critical findings.

## Output
A findings table: severity (Critical/High/Medium/Low) → file:line → issue → fix. Critical/High block phase completion.
