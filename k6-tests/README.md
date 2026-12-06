# k6 tests

Load and idempotency stress tests — implemented in **Phase 5** (see `.agent/skills/chaos-qa-engineer/SKILL.md`).

Planned scripts:
| Script | Purpose |
|---|---|
| `smoke.js` | 1 VU sanity check of the transfer flow |
| `load.js` | Ramp to target TPS; thresholds `p(99)<500ms`, `http_req_failed<1%` |
| `idempotency-storm.js` | Many VUs share one `Idempotency-Key`; exactly one debit |

Run: `k6 run k6-tests/<script>.js` (install: `brew install k6`). Results go to `k6-tests/results/` (git-ignored).
