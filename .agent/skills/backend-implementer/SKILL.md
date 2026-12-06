---
name: backend-implementer
description: >-
  Use this skill when implementing or modifying Java/Spring Boot code in services/ (payment-service,
  mock-core-esb, notification-service, audit-service) for FinFlow Engine — new endpoints, Flyway migrations,
  JPA entities, Resilience4j, Kafka/outbox, Redisson. Enforces the money-safety rules and the verification loop.
---

# Backend Implementer

## Preconditions
- An approved spec exists in `docs/specs/` (otherwise run the `spec-architect` skill first).
- Infra is up: `make infra-up` (or `docker compose -f infra/docker-compose.yml up -d`).

## Implementation loop
1. **Migration first**: add `V{n}__*.sql` in the service's `src/main/resources/db/migration`. Never modify applied files.
2. **Domain**: entities + enums. State enums expose `boolean canTransitionTo(Status next)`. Money = `BigDecimal`.
   IDs = ULID (`CHAR(26)`). Stateful entities have `@Version`.
3. **Infrastructure**: repositories (conditional updates for transitions), HTTP clients with explicit
   connect/read timeouts, outbox writer.
4. **Application service**: transaction boundaries here. Pattern for money writes:
   ```java
   var transfer = tx.execute(s -> tx1CreateProcessing(cmd));      // TX1 — commits
   CoreResult r = coreClient.transfer(transfer.id(), ...);          // NO transaction
   tx.execute(s -> tx2Finalize(transfer.id(), r));                  // TX2 — commits
   ```
   Map exceptions: breaker open / bulkhead full → `FAILED` + 503; timeout / IO → `PENDING_VERIFY` + 202.
5. **API**: controller + `record` DTOs + `ProblemDetail` errors. No entity leaves the service.
6. **Tests**: unit tests for state machine & mapping; Testcontainers integration test for the endpoint; a concurrency
   test for anything idempotent or balance-related.

## Self-review checklist (answer each before declaring done)
- [ ] No `@Transactional` method performs an HTTP call or `KafkaTemplate.send()`.
- [ ] No `double`/`float` for money; `RoundingMode` explicit.
- [ ] Every status change uses `canTransitionTo()` + version-guarded update.
- [ ] Idempotency: duplicate key → same response; different body → 422; concurrent → exactly one effect.
- [ ] Logs mask account numbers; no PII in exception messages.
- [ ] `@Retry` only on idempotent GETs.
- [ ] New metrics/log lines carry `traceId`.

## Verify
```bash
cd services && ./mvnw -pl <service> -am verify        # unit + Testcontainers tests
./mvnw -pl <service> spring-boot:run                  # then: curl localhost:<port>/actuator/health
```
Record the change in `docs/AI_COLLABORATION_LOG.md`.
