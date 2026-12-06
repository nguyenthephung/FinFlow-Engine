---
trigger: glob
globs: frontend/**
description: Next.js frontend conventions for the FinFlow Fintech Command Center UI.
---

# 03 — Frontend: Fintech Command Center (Next.js)

## Stack
- **Next.js (App Router) + React + TypeScript (strict)**, Tailwind CSS v4, **shadcn/ui** components (`src/components/ui`).
- Package manager: `npm` (lockfile committed). Dev server port **3000**.
- Server Components by default; add `"use client"` only for interactivity (forms, WebSocket, charts).
- Data fetching from backends goes through `src/lib/api/*` typed clients — never call `fetch` ad hoc in components.
- Backend base URLs come from env (`NEXT_PUBLIC_*` only for values safe to expose); see `frontend/.env.example`.

## Money & data display
- Never use JS `number` arithmetic for money. Amounts travel as **strings** (e.g. `"1500000.00"`) and are formatted
  with `Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' })`. Use a decimal library if math is required.
- Mask account numbers in the UI (`****1234`) unless the user explicitly reveals them.
- Every transfer submit generates an `Idempotency-Key` with `crypto.randomUUID()` **once per user intent**, and reuses it
  on retry of the same intent.

## Status semantics (must be visually distinct)
| Status | Meaning | Color token |
|---|---|---|
| `SUCCESS` | Settled at Core | emerald |
| `FAILED` | Definitely not debited | red |
| `PROCESSING` | In flight | sky |
| `PENDING_VERIFY` | Unknown outcome, reconciler checking — NOT a failure | amber |
| `MANUAL_REVIEW` | Needs a human | violet |

## UX principles
- Dark-first "command center" aesthetic; dense but legible; monospace for IDs, hashes, amounts.
- Show `transferId`, `traceId` and copy buttons wherever a transaction appears.
- Realtime updates via STOMP over WebSocket; always handle reconnect and show connection state.
- Accessibility: keyboard reachable controls, `aria-*` on custom widgets, color is never the only signal (add icon/label).

## Structure
```
src/app/            # routes (App Router)
src/components/ui/  # shadcn primitives (generated — do not hand-edit heavily)
src/components/     # feature components (transfer/, chaos/, xray/, audit/)
src/lib/            # api clients, formatters, utils
```

## Quality gates
- `npm run lint` and `npm run build` must pass before a phase is considered done.
