---
name: frontend-taste
description: >-
  Use this skill whenever designing, building, polishing, or reviewing any Next.js/React/Tailwind UI in frontend/
  for FinFlow Engine (Transfer Console, Transaction X-Ray, Chaos Control Panel, Maker-Checker Queue, Audit WORM
  Verifier, EOD Reconciliation). Enforces the High-Density Fintech Ops Console design system distilled from
  leonxlnx/taste-skill and heydamir/unslop — zero AI slop, tabular-nums for all amounts and latencies, monospace +
  1-click Copy for IDs/hashes, strict semantic status colors, crisp 1px hairline borders, and high information density.
---

# Frontend Taste — High-Density Fintech Ops Console

> Distilled and adapted for **FinFlow Engine** from:
> - [`leonxlnx/taste-skill`](https://github.com/leonxlnx/taste-skill) (tasteskill 2.5 — anti-slop craft, one design system, real product UI, sharp radius for fintech/dev tools, plain copy, strict accessibility & contrast)
> - [`heydamir/unslop`](https://github.com/heydamir/unslop) by Damir Sokolovsky ([@heydamir](https://x.com/heydamir), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) — quiet chrome, neutral ramp, 9-pass redline discipline, 4px grid, anti-slop checklist)
> - FinFlow Engine frontend rules in `.agent/rules/03-frontend-fintech-ui.md`

---

## 1. Design Direction (Fixed for FinFlow Engine)

- **Product:** High-reliability internal bank-transfer operations console for engineers, SREs, and banking ops.
- **Character:** Dense, exact, instrumental — like a Bloomberg terminal meets Stripe/Linear ops tooling. Never "flashy", "playful", or "marketing SaaS".
- **World:** Dark-first operations desk, instruments, ledgers, and night shifts. Neutral graphite/zinc surfaces so operational data and semantic status signals carry 100% of the visual attention.
- **Signature detail:** Crisp 1px hairline grids, live monospace telemetry (`tabular-nums`), and 1-click Copy chips on every cryptographic/trace identifier.

---

## 2. Non-Negotiable Fintech Ops Console Rules

### Rule 1 — Zero AI Slop (Hard Bans)
Never ship any of the following:
- **No flashy gradients or glows:** No purple/blue/violet/pink gradients on backgrounds, cards, buttons, or active nav items; no gradient text; no colored drop-shadows or neon glows (`shadow-[0_0_20px_...]`); no radial color washes, blurred orbs, glassmorphism, or decorative bento/noise gimmicks.
- **No emojis in UI:** Zero emojis (`🚀`, `✨`, `💰`, `⚠️`, `👋`) in nav items, labels, badges, headings, or status pills. Use `lucide-react` line icons only.
- **No marketing fluff or greetings:** No `Welcome back!`, no exclamation marks (`!`/`!!`), no `PRO` / `New ✨` / `Beta` pills, no hype words (`supercharge`, `seamless`, `unlock`, `magic`, `AI-powered`).
- **No fake placeholder data:** Never display `$123,456`, `[X]`, or Lorem Ipsum. Use realistic VND amounts, masked accounts (`****1234`), valid ULIDs, UUID v4s, and 64-hex SHA-256 hashes.
- **No gratuitous motion:** No `animate-pulse`/`animate-ping` on non-live elements, no `transition-all`, no `hover:scale` on cards, no bouncy springs, no scroll-triggered fade-ins on rows/cards, no parallax.

### Rule 2 — `tabular-nums` for Every Money Amount & Latency Metric
- Every monetary figure (transfer amount, account balance, EOD delta), latency (`ms`, `p50`, `p95`, `p99`), throughput (`TPS`), retry count, and timestamp **MUST** use `font-mono tabular-nums`.
- Right-align all numeric columns in tables (`text-right`) so digits line up vertically across rows with zero horizontal jitter when values update.
- Amounts travel as strings from the API (never JS `number` arithmetic) and render in one consistent format per screen via `Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' })` (or explicit `VND` suffix with consistent decimals).

### Rule 3 — Monospace + 1-Click Copy for All Technical Identifiers
Every occurrence of the following fields **MUST** render in `font-mono` with a **1-click Copy button**:
- `transferId` (26-char ULID)
- `Idempotency-Key` (UUID v4)
- `traceId` / `traceparent` (W3C 32-hex)
- `externalRef` / `coreTxnId` / `approvalId`
- `SHA-256 Hash` (`prevHash`, `recordHash`, `fileSha256` in Audit WORM Verifier)

**Copy component contract:**
- Show full value when space permits, or middle-truncate (`01JQ...9X2A` / `a3f9c1...8e4b`) with full value in `title` / tooltip.
- Clicking the copy button copies the **full untruncated value** via `navigator.clipboard.writeText(...)` and swaps the `Copy` icon to `Check` (emerald) for `1500ms`.
- Must be keyboard reachable (`<button type="button">`) with descriptive `aria-label` (e.g. `Copy transferId`).

### Rule 4 — Strict Semantic Color System (Green / Amber / Red Only for Status)
Chrome stays strictly neutral graphite/zinc. Color carries **operational meaning only** — never decoration. Always pair color with an icon and an explicit text label (color is never the sole signal):

| Semantic Color | Tailwind Tokens (Dark Surface) | Allowed Meanings |
|---|---|---|
| **Green** (`emerald`) | `text-emerald-400`, `bg-emerald-500/10`, `border-emerald-500/25` | `SUCCESS`, `POSTED`, `VALID` (Audit Hash Chain), `CLOSED` (Circuit Breaker), `UP` / `CONNECTED` |
| **Yellow / Amber** (`amber`) | `text-amber-400`, `bg-amber-500/10`, `border-amber-500/25` | `PENDING_VERIFY` (unknown outcome — reconciler checking, **NEVER red**), `PENDING_APPROVAL`, `HALF_OPEN` (Breaker), `HIGH_LATENCY` / `RECONNECTING` / `OPEN` exception |
| **Red** (`red`) | `text-red-400`, `bg-red-500/10`, `border-red-500/25` | `FAILED`, `REJECTED`, `TAMPERED` (Audit Hash Chain), `OPEN` (Circuit Breaker), `CORE_DOWN`, `DISCONNECTED`, `DLT` |
| **Neutral** (`zinc`) | `text-zinc-300`, `bg-zinc-800/60`, `border-zinc-700/60` | `DRAFT`, `RESOLVED`, `IDLE`, inactive controls, metadata |

*Note:* Per `.agent/rules/03-frontend-fintech-ui.md`, if a screen must additionally distinguish `PROCESSING` (in-flight) or `MANUAL_REVIEW` (human queue) from `PENDING_VERIFY`, use flat, muted hairline badges (`sky` for `PROCESSING`, `violet` text/hairline badge only for `MANUAL_REVIEW` — never violet backgrounds, gradients, or glows).

### Rule 5 — High Information Density & Sharp Hairline Borders
- **Surface ramp (dark-first):** Depth comes from subtle neutral surface steps and crisp **1px hairline borders** (`border-white/10` or `border-zinc-800`), never drop-shadows:
  - Canvas: `#09090b` (`bg-zinc-950`)
  - Raised panel / card / sidebar: `#111114` (`bg-zinc-900/70`)
  - Elevated control / hover row: `#18181b` (`bg-zinc-900`)
  - Hairline border: `1px solid rgba(255, 255, 255, 0.08)` (`border-zinc-800` / `border-white/[0.08]`)
- **Sharp radii:** Fintech/dev-tool geometry — `rounded` (`4px`) for inputs, buttons, badges, keycaps; `rounded-md` (`6px`) for panels and cards. Never pill-shaped cards or oversized `rounded-2xl` containers.
- **Compact 4px spacing scale:** Every margin, padding, gap, and height sits on the 4px grid (`4, 8, 12, 16, 20, 24`). No arbitrary values (`mt-[13px]`, `py-[11px]`).
  - Sidebar width: `224px–248px`, nav rows `32px` tall, `2px–4px` gap.
  - Table rows: `32px–36px` tall, horizontal padding `12px`, clear states for header, default, hover, selected, and keyboard focus.
  - Panel padding: `12px–16px`; page edge padding: `16px–24px`.
  - Nesting limit: at most **2 bordered boxes deep** (avoid card-inside-card-inside-card).
- **Layout rhythm:** Full-viewport desktop shell (never shrink an ops console into a narrow centered column). Vary proportions: compact KPI stat strip above a wide ledger/X-Ray table, or 2-column split (e.g. Transfer Form + Live X-Ray Inspector).

---

## 3. Typography, Icons, Copy & Motion Discipline

### Typography
- **Two families max:** Clean sans-serif for UI chrome + sharp monospace (`JetBrains Mono` / `Geist Mono`) for IDs, hashes, amounts, latencies, JSON payloads, and timestamps.
- **Weights:** `400` (body/table cells) and `500` (labels/headings), `600` at most for rare emphasis. Never `700–900` heavy headings. Hierarchy comes from size and 3 text roles (`text-zinc-100` primary, `text-zinc-400` secondary, `text-zinc-500` muted).
- **Case & tracking:** Sentence case for headings and labels (avoid shouting `ALL CAPS` with wide tracking except tiny 10–11px table column headers if needed, and never negative letter-spacing on small text). No italics for emphasis.

### Icons
- One set only: `lucide-react`.
- Uniform `16px` (`h-4 w-4`) size and `1.5` stroke width everywhere in dense UI (`14px` inside compact badges/copy buttons).
- Icons inherit their text role color (secondary/muted), except semantic status icons paired with status text. Fixed icon box width so labels align in a single vertical column.

### Copy
- Direct, factual, domain-exact labels: `Submit transfer`, `Run EOD reconciliation`, `Verify hash chain`, `Inject TIMEOUT_AFTER_DEBIT`.
- Buttons are `<verb> <object>`. No trailing periods on headings, labels, or buttons.
- Changes/deltas state their reference (`p95 142 ms vs 500 ms SLA`).
- Error banners surface RFC 9457 `ProblemDetail` fields cleanly (`errorCode`, `detail`, `Retry-After` countdown if `503`).

### Motion & Live Telemetry
- Transitions name explicit properties (`transition-colors duration-150 ease-out`) — never `transition-all`.
- Hover is a subtle surface/border step; active press is `active:scale-[0.99]`.
- A single subtle live dot is allowed **only** for genuinely live connections (WebSocket STOMP `CONNECTED` indicator, active Chaos fault banner). Respect `prefers-reduced-motion`.

---

## 4. Redline Pass Order (When Building or Polishing a Screen)

Apply changes in this order (adapted from `unslop`):
1. **Spacing & Grid** — Enforce 4px scale, equal row heights, aligned columns, max 2-level box nesting.
2. **Color & Borders** — Strip gradients/glows, enforce neutral dark ramp + 1px hairlines + semantic status tokens only.
3. **Icons** — Replace any emoji or mixed icons with uniform `lucide-react` 16px/1.5px line icons.
4. **Copy** — Remove fluff, greetings, hype, and exclamation marks; verify domain accuracy and PII masking (`****1234`).
5. **Typography & Numbers** — Enforce `font-mono tabular-nums` on all amounts/latencies, weights 400–500, right-aligned numeric columns.
6. **Identifiers & Copy UX** — Add monospace + 1-click Copy buttons to every `transferId`, `Idempotency-Key`, `traceId`, and `SHA-256 Hash`.
7. **Layout & States** — Verify empty, loading (skeleton), error (`ProblemDetail`), selected, and keyboard `:focus-visible` states.
8. **Motion & Perf** — Remove `transition-all` / non-live pulses; run `npm run lint` and `npm run build`.

---

## 5. Pre-Ship Verification Checklist

Before declaring any frontend feature or phase complete:
- [ ] Zero gradients, glows, colored shadows, glassmorphism, or emojis anywhere in the UI.
- [ ] Every amount, balance, TPS, and latency uses `font-mono tabular-nums` and right-aligns in tables.
- [ ] Every `transferId`, `Idempotency-Key`, `traceId`, and `SHA-256 Hash` uses `font-mono` + working 1-click Copy button with visual confirmation.
- [ ] Status colors follow strict green / amber / red semantics paired with icon + text label (`PENDING_VERIFY` is amber, never red).
- [ ] Crisp 1px hairline borders, sharp radii (`4px–6px`), 4px spacing grid, high information density.
- [ ] Account numbers masked (`****1234`) by default; `Idempotency-Key` generated once per user intent and reused on retry.
- [ ] Keyboard accessible (`Tab` + visible focus ring + `aria-label` on icon-only copy buttons); contrast ≥ 4.5:1.
- [ ] `npm run lint` and `npm run build` pass with zero errors.
