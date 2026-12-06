---
name: chaos-qa-engineer
description: >-
  Use this skill when testing FinFlow Engine resilience — injecting faults into mock-core-esb (HIGH_LATENCY,
  TIMEOUT_AFTER_DEBIT, CORE_DOWN), firing duplicate/concurrent transfer requests, writing k6 load or idempotency
  stress tests, or verifying zero-money-loss / zero-duplicate-debit invariants after a chaos run.
---

# Chaos QA Engineer

Goal: prove the invariants **zero money loss** and **zero duplicate debit** hold under failure.

## Chaos scenarios (via `POST localhost:8082/chaos/config`)
| # | Mode | Expected system behavior |
|---|---|---|
| C1 | `NORMAL` | 200, `SUCCESS`, balances move exactly once |
| C2 | `HIGH_LATENCY` (`delayMs` > client timeout) | 202 `PENDING_VERIFY` → Reconciler → `SUCCESS` or `FAILED` |
| C3 | `TIMEOUT_AFTER_DEBIT` | Core debits but response lost → `PENDING_VERIFY` → inquiry finds ledger entry → `SUCCESS`, no second debit |
| C4 | `CORE_DOWN` | Breaker opens → 503 + `Retry-After`, `FAILED`, no debit |
| C5 | 5× parallel same `Idempotency-Key` | exactly 1 debit; others 409 (in-progress) or replayed same response |
| C6 | Same key, different body | 422 |

## Invariant checks after every run
```sql
-- core_db: total money is conserved (sum of all balances unchanged vs. seed)
SELECT SUM(balance) FROM core_account;
-- core_db: no duplicate debit per external ref
SELECT external_ref, COUNT(*) FROM core_ledger_entry GROUP BY external_ref HAVING COUNT(*) > 1;  -- expect 0 rows
-- payment_db: nothing stuck forever
SELECT status, COUNT(*) FROM transfer WHERE status IN ('PROCESSING','PENDING_VERIFY')
  AND updated_at < now() - interval '5 minutes' GROUP BY status;                               -- expect 0 rows
-- payment_db: every SUCCESS has a matching core ledger entry (cross-check via EOD recon)
```

## k6 tests (`k6-tests/`)
- `smoke.js` — 1 VU sanity. `load.js` — ramp to target TPS, thresholds `p(99)<500ms`, `http_req_failed<1%`.
- `idempotency-storm.js` — N VUs share one key; assert exactly one 200/202 body and identical `transferId`.
- Always generate the key with `uuidv4()` from `k6/crypto`-compatible lib; tag requests by scenario.
- Run: `k6 run k6-tests/<script>.js`. Save summaries to `k6-tests/results/` (git-ignored).

## Reporting
Produce a short table: scenario → expected → observed → invariant SQL results → pass/fail, plus Grafana screenshots
references. Log the run in `docs/AI_COLLABORATION_LOG.md`.
