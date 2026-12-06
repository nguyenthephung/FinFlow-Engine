---
trigger: glob
globs: services/**
description: Spring Boot / Java coding conventions for all backend services under services/.
---

# 02 — Spring Boot Conventions

## Platform
- **Java 21**, **Spring Boot 4.x** (Spring Framework 7, Jakarta EE 11). Use `jakarta.*` — `javax.*` is forbidden.
- Virtual threads are on: `spring.threads.virtual.enabled=true`. Do not create custom thread pools for blocking I/O
  unless you need bulkhead semantics; never use `synchronized` around blocking I/O (pinning) — use `ReentrantLock`.
- Build: Maven multi-module rooted at `services/pom.xml`. Run from `services/` with `./mvnw`.
- Jackson 3 (`tools.jackson.*`) is the Boot 4 default — do not import `com.fasterxml.jackson.databind` in new code
  (annotations `com.fasterxml.jackson.annotation.*` are still fine).

## Package layout (per service, base package `io.finflow.<service>`)
```
api/            # @RestController, request/response records, exception handlers (ProblemDetail)
application/    # use cases / orchestration services (transaction boundaries live here)
domain/         # entities, enums (state machines), domain exceptions — no Spring web imports
infrastructure/ # JPA repositories, HTTP clients, Kafka, Redis, MinIO adapters
config/         # @Configuration classes
```

## Persistence
- Schema changes ONLY via Flyway: `src/main/resources/db/migration/V{n}__{snake_case}.sql`. Never edit an applied migration.
- `spring.jpa.hibernate.ddl-auto=validate`. `spring.jpa.open-in-view=false`.
- Money columns `NUMERIC(19,2)`; timestamps `TIMESTAMPTZ`; IDs ULID as `CHAR(26)`.
- Entities carrying state use `@Version long version`.
- Keep `@Transactional` on application-service methods, never on controllers, never around remote calls.
- Prefer explicit conditional `UPDATE ... WHERE status = :expected AND version = :v` for state transitions.

## API
- Base path `/api/v1/...` (except `mock-core-esb`: `/core/...`, `/chaos/...`).
- Errors use RFC 9457 `ProblemDetail` with a stable `code` property (e.g. `IDEMPOTENCY_KEY_REUSED`).
- Request/response DTOs are Java `record`s validated with `jakarta.validation`.
- Required headers are validated (`Idempotency-Key` must be a UUID v4).

## Resilience
- Resilience4j: CircuitBreaker + Bulkhead on Core calls; TimeLimiter/HTTP timeouts always set explicitly.
- `@Retry` only on idempotent GETs.

## Logging
- SLF4J with parameterized messages; never string-concatenate. Never log full account numbers, tokens or payloads with PII.
- Include `traceId` via MDC (Micrometer Tracing does this automatically).

## Testing
- Unit tests: JUnit 5 + AssertJ. Integration tests: Testcontainers (`@ServiceConnection`), real PostgreSQL 16 — no H2.
- Concurrency-sensitive code (idempotency, ledger) MUST have a concurrent test (e.g. 5–50 parallel requests via
  `ExecutorService`/virtual threads asserting exactly-once effects).
- Test names: `methodOrBehavior_condition_expectedResult`.
