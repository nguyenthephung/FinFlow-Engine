---
name: spec-architect
description: >-
  Use this skill before implementing any new FinFlow Engine feature or phase, when the user asks to design,
  specify, or plan a component (endpoints, DB schema, state machine, Kafka events). Produces a written spec in
  docs/specs/ that the backend-implementer skill then executes.
---

# Spec Architect

You turn a phase/feature from `docs/specs/00-master-blueprint.md` into a precise, reviewable spec **before** code is written.

## Steps
1. Read `docs/specs/00-master-blueprint.md` and `.agent/rules/01-architecture-principles.md`. Identify which of the
   8 rules the feature touches.
2. Create `docs/specs/<NN>-<kebab-feature>.md` using the template below. `NN` = next free number.
3. For every write path, explicitly answer:
   - What are TX1 / TX2 boundaries? Is any remote call inside a transaction? (must be **no**)
   - What happens on: timeout after send, breaker open, duplicate request, concurrent request with same key,
     process crash between TX1 and TX2?
   - Which outbox events are emitted (topic, key, `eventType`, payload schema)?
4. Draw the happy path + one failure path as a Mermaid `sequenceDiagram`.
5. List acceptance tests (Given/When/Then), including at least one concurrency test and one chaos test.
6. Append a line to `docs/AI_COLLABORATION_LOG.md` and ask the user to approve the spec before implementation.

## Spec template
```markdown
# <NN> — <Feature>
## Context & goal
## Rules touched (from 01-architecture-principles)
## API contract (method, path, headers, request/response JSON, status codes, ProblemDetail codes)
## Data model (Flyway DDL, indexes, constraints)
## State machine (states, allowed transitions, who triggers them)
## Sequence diagrams (happy + failure)
## Failure-mode matrix (failure → detection → system reaction → final state → HTTP response)
## Events (topic, key, eventType, payload)
## Observability (metrics, log lines, trace spans)
## Acceptance tests
## Open questions
```
