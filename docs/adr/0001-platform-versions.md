# ADR-0001 — Platform versions & image choices

- **Status:** Accepted
- **Date:** 2026-12-06

## Context
The master blueprint (written as a version guide) specifies Spring Boot 3.4+, Next.js 15, `minio/minio`,
`provectuslabs/kafka-ui`. At Phase 0 time the ecosystem had moved:
- Spring Initializr only offers Boot 4.x; OSS support for Boot 3.5 has ended.
- Next.js 16 is the current stable major.
- MinIO stopped publishing official Docker images; `provectuslabs/kafka-ui` is archived (continued as `kafbat/kafka-ui`).

## Decision
| Area | Choice |
|---|---|
| Backend | Java 21 + **Spring Boot 4.2.0** (Spring Framework 7, Jakarta EE 11, Jackson 3), Maven multi-module |
| Frontend | **Next.js 16** App Router, React 19, TypeScript strict, Tailwind v4, shadcn/ui |
| Kafka | `apache/kafka:3.8.0` (KRaft), as specified |
| Kafka UI | `kafbat/kafka-ui:v1.5.1` |
| Object store | `pgsty/minio` (community build of MinIO server) + `pgsty/mc`; bucket created with **object lock** |
| Observability | `prom/prometheus:v3.16.0`, `grafana/grafana:13.0.14` (Grafana on host port 3001; Next.js uses 3000) |

All images are pinned (no `:latest`) for reproducible demos.

## Consequences
- Boot 4 specifics to respect: modular starters (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, …),
  Jackson 3 (`tools.jackson.*`), Testcontainers 2 (`org.testcontainers.postgresql.PostgreSQLContainer`).
- Resilience4j / Redisson must be used in versions compatible with Boot 4 (verify at Phase 1).
- Swapping MinIO for any S3-compatible store later only requires config changes (S3 API).
