import {
  Ban,
  Flame,
  Gauge,
  KeyRound,
  Repeat,
  ShieldAlert,
  ShieldCheck,
  Users,
  Wallet,
  Zap,
} from 'lucide-react';
import type { ChaosMode } from '../types/api';

export type PlaybookTabKey = 'transfer' | 'chaos' | 'xray' | 'audit';
export type PlaybookRoleKey = 'USER' | 'MAKER' | 'CHECKER';
export type PlaybookCategory = 'validation' | 'approval' | 'chaos' | 'audit';

export interface TransferFormPreset {
  nonce: number;
  fromAccount: string;
  toAccount: string;
  amount: string;
  description: string;
  regenerateKey?: boolean;
}

export interface ApprovalFormPreset {
  nonce: number;
  openCreateForm: boolean;
  fromAccount: string;
  toAccount: string;
  amount: string;
  description: string;
}

export interface ChaosFormPreset {
  nonce: number;
  mode: ChaosMode;
  delayMs: number;
}

export interface PlaybookScenario {
  id: string;
  number: string;
  category: PlaybookCategory;
  title: string;
  businessRule: string;
  summary: string;
  targetTab: PlaybookTabKey;
  role?: PlaybookRoleKey;
  actorId?: string;
  steps: string[];
  expectedOutcome: string;
  icon: typeof Zap;
  transferPreset?: Omit<TransferFormPreset, 'nonce'>;
  approvalPreset?: Omit<ApprovalFormPreset, 'nonce'>;
  chaosPreset?: Omit<ChaosFormPreset, 'nonce'>;
}

export const PLAYBOOK_CATEGORIES: Array<{ key: PlaybookCategory | 'all'; label: string }> = [
  { key: 'all', label: 'All' },
  { key: 'validation', label: 'Validation & Idempotency' },
  { key: 'approval', label: '4-Eyes Approval' },
  { key: 'chaos', label: 'Chaos & Recovery' },
  { key: 'audit', label: 'Audit & EOD' },
];

export const DEMO_SCENARIOS: PlaybookScenario[] = [
  {
    id: 'idempotency-storm',
    number: '01',
    category: 'validation',
    title: 'Double-Submit & Idempotency Storm',
    businessRule: 'Rule 4 · Zero Duplicate Debit',
    summary:
      'Prove that parallel double-clicks and network retries sharing one Idempotency-Key never debit the source account twice.',
    targetTab: 'transfer',
    role: 'USER',
    actorId: 'user-001',
    icon: Zap,
    steps: [
      'Click Fire 5x Duplicate Requests to send 5 parallel transfers sharing one UUID v4 Idempotency-Key.',
      'Check the Before/After Balance Delta — source account decreases by exactly 100,000 VND (1 debit, 4 replay/409).',
      'Click Submit Transfer again with the same key to observe HTTP 200 Replayed served from cache (~15 ms).',
    ],
    expectedOutcome: 'Exactly 1 Core ledger debit; sequential retry returns 200 Replayed.',
    transferPreset: {
      fromAccount: '1000000001',
      toAccount: '1000000002',
      amount: '100000.00',
      description: 'Idempotency storm verification',
      regenerateKey: true,
    },
  },
  {
    id: 'idempotency-key-reused',
    number: '02',
    category: 'validation',
    title: 'Idempotency Key Reuse / Payload Tampering',
    businessRule: 'Rule 4 · SHA-256 Request Hash',
    summary:
      'Verify that reusing an existing Idempotency-Key with a modified amount or memo is blocked by SHA-256 request hash validation.',
    targetTab: 'transfer',
    role: 'USER',
    actorId: 'user-001',
    icon: KeyRound,
    steps: [
      'Click Submit Transfer once with 100,000 VND to bind the current Idempotency-Key.',
      'Keep the same Idempotency-Key (do NOT click New Key), change Transfer Amount to 250000.00.',
      'Click Submit Transfer again to observe HTTP 422 IDEMPOTENCY_KEY_REUSED.',
    ],
    expectedOutcome: 'Server rejects mismatched payload with 422; zero second debit.',
    transferPreset: {
      fromAccount: '1000000001',
      toAccount: '1000000002',
      amount: '100000.00',
      description: 'Key reuse tamper check',
      regenerateKey: true,
    },
  },
  {
    id: 'frozen-account-block',
    number: '03',
    category: 'validation',
    title: 'Frozen Account Compliance Block',
    businessRule: 'Rule 1 · Core Account Status Guard',
    summary:
      'Attempt to debit seeded account 1000000099 (Frozen Test Account) and verify Core Banking rejects the transfer immediately.',
    targetTab: 'transfer',
    role: 'USER',
    actorId: 'user-001',
    icon: Ban,
    steps: [
      'Source Account is pre-selected as ****0099 (Frozen Test Account, status FROZEN).',
      'Click Submit Transfer to attempt a 100,000 VND debit.',
      'Observe HTTP 422 ACCOUNT_FROZEN returned from Core Banking with zero balance change.',
    ],
    expectedOutcome: '422 ACCOUNT_FROZEN; frozen account balance stays untouched.',
    transferPreset: {
      fromAccount: '1000000099',
      toAccount: '1000000002',
      amount: '100000.00',
      description: 'Frozen account compliance test',
      regenerateKey: true,
    },
  },
  {
    id: 'insufficient-funds',
    number: '04',
    category: 'validation',
    title: 'Insufficient Funds Conditional Debit',
    businessRule: 'Rule 1 · WHERE balance >= :amt',
    summary:
      'Verify that Core Banking atomic conditional SQL debit prevents overdrafts even under concurrent or back-to-back transfers.',
    targetTab: 'transfer',
    role: 'USER',
    actorId: 'user-001',
    icon: Wallet,
    steps: [
      'Source ****0005 (Hoang Van E, seeded at 50M VND) is pre-filled with 30,000,000 VND.',
      'Click Submit Transfer once (succeeds if balance >= 30M, leaving 20M VND).',
      'Click New Key, then click Submit Transfer a second time to trigger HTTP 422 INSUFFICIENT_FUNDS.',
    ],
    expectedOutcome: 'Second transfer fails cleanly with 422 INSUFFICIENT_FUNDS; balance never goes negative.',
    transferPreset: {
      fromAccount: '1000000005',
      toAccount: '1000000002',
      amount: '30000000.00',
      description: 'Insufficient funds overdraft guard test',
      regenerateKey: true,
    },
  },
  {
    id: 'self-transfer-validation',
    number: '05',
    category: 'validation',
    title: 'Same-Account Self-Transfer Guard',
    businessRule: 'Rule 7 · Input Validation',
    summary:
      'Verify that transferring from an account to itself is rejected immediately at the Payment Service boundary before touching Core.',
    targetTab: 'transfer',
    role: 'USER',
    actorId: 'user-001',
    icon: Repeat,
    steps: [
      'Both Source Account and Destination Account are pre-filled as ****0001.',
      'Click Submit Transfer to verify immediate validation rejection.',
      'Observe HTTP 400/422 validation error with zero Core Banking call.',
    ],
    expectedOutcome: 'Rejected at payment-service input validation before any ledger write.',
    transferPreset: {
      fromAccount: '1000000001',
      toAccount: '1000000001',
      amount: '100000.00',
      description: 'Self-transfer validation test',
      regenerateKey: true,
    },
  },
  {
    id: 'maker-checker-4-eyes',
    number: '06',
    category: 'approval',
    title: 'High-Value 4-Eyes Approval (> 50M VND)',
    businessRule: 'Rule 8 · Segregation of Duties',
    summary:
      'Enforce dual control for treasury transfers exceeding 50,000,000 VND, including self-approval block and Return/Approve state machine.',
    targetTab: 'transfer',
    role: 'MAKER',
    actorId: 'maker-01',
    icon: Users,
    steps: [
      'Optional: Click Submit Transfer on the left with 75,000,000 VND to observe HTTP 422 APPROVAL_REQUIRED.',
      'In Approval Queue (right), click Create Request as maker-01.',
      'Attempt to click Approve while still maker-01 to verify server-side HTTP 403 MAKER_CHECKER_SAME_USER.',
      'Switch the top role selector to Checker (checker-01) and click Return (to test Maker edit/resubmit) or Approve to settle.',
    ],
    expectedOutcome: '422 blocks direct transfer; 403 blocks self-approval; Checker settles cleanly.',
    transferPreset: {
      fromAccount: '1000000001',
      toAccount: '1000000002',
      amount: '75000000.00',
      description: 'High-value treasury settlement',
      regenerateKey: true,
    },
    approvalPreset: {
      openCreateForm: true,
      fromAccount: '1000000001',
      toAccount: '1000000002',
      amount: '75000000.00',
      description: 'High-value treasury settlement',
    },
  },
  {
    id: 'high-latency-pool-isolation',
    number: '07',
    category: 'chaos',
    title: 'High Latency & HikariCP Pool Isolation',
    businessRule: 'Rule 2 · Split TX1 / TX2',
    summary:
      'Inject 1500 ms latency before Core commit to prove outbound HTTP runs outside @Transactional without starving DB connections.',
    targetTab: 'chaos',
    icon: Gauge,
    steps: [
      'Click Apply HIGH_LATENCY (1500 ms delay is pre-selected for you).',
      'Go to Internal Transfers and click Submit Transfer (or Fire 5x Duplicate Requests).',
      'Observe transfers completing with HTTP 200 SUCCESS (~1500 ms) while Bulkhead & DB pool remain healthy.',
      'Return to Chaos & Resilience and click Reset to Normal when done.',
    ],
    expectedOutcome: 'Transfers succeed cleanly (~1500 ms) with zero DB pool exhaustion.',
    chaosPreset: {
      mode: 'HIGH_LATENCY',
      delayMs: 1500,
    },
  },
  {
    id: 'timeout-after-debit',
    number: '08',
    category: 'chaos',
    title: 'Timeout After Debit & Reconciler Recovery',
    businessRule: 'Rule 3 · Timeout != Failed',
    summary:
      'Simulate Core Banking committing a debit before timing out, then recover the true outcome via Reconciler and inspect all 6 stages in X-Ray.',
    targetTab: 'chaos',
    icon: Flame,
    steps: [
      'Click Apply TIMEOUT_AFTER_DEBIT (5000 ms delay is pre-selected for you).',
      'Go to Internal Transfers and click Submit Transfer — observe amber HTTP 202 PENDING_VERIFY (never red).',
      'Return to Chaos & Resilience, click Reset to Normal, then click Trigger Reconciler Run-Once.',
      'Open the transfer in Transaction X-Ray to trace all 6 correlated stages across all 4 services.',
    ],
    expectedOutcome: '202 PENDING_VERIFY recovers to SUCCESS with zero second debit.',
    chaosPreset: {
      mode: 'TIMEOUT_AFTER_DEBIT',
      delayMs: 5000,
    },
  },
  {
    id: 'core-down-circuit-breaker',
    number: '09',
    category: 'chaos',
    title: 'Core Outage & Circuit Breaker Fail-Fast',
    businessRule: 'Rule 2 & 3 · Resilience4j Protection',
    summary:
      'Trip the Resilience4j Circuit Breaker to OPEN during a Core Banking outage so subsequent requests fail fast without exhausting threads.',
    targetTab: 'chaos',
    icon: ShieldAlert,
    steps: [
      'Click Apply CORE_DOWN to return immediate 503 errors with zero DB writes.',
      'Switch to Internal Transfers and submit 5–6 transfers (click New Key between attempts).',
      'Return to Chaos & Resilience to watch the Circuit Breaker state flip to red OPEN.',
      'Submit one more transfer to verify instant 503 fail-fast with live Retry-After countdown.',
    ],
    expectedOutcome: 'Breaker opens; fail-fast 503 + Retry-After with zero Core debit.',
    chaosPreset: {
      mode: 'CORE_DOWN',
      delayMs: 0,
    },
  },
  {
    id: 'audit-worm-eod-recon',
    number: '10',
    category: 'audit',
    title: 'Audit WORM Integrity & EOD Reconciliation',
    businessRule: 'Rule 7 · Tamper-Evident Compliance',
    summary:
      'Recompute cryptographic SHA-256 hash chains from immutable MinIO WORM snapshots and run T+0 End-of-Day ledger reconciliation.',
    targetTab: 'audit',
    icon: ShieldCheck,
    steps: [
      'Click Run Integrity Check to recompute SHA-256 hash chains from MinIO WORM objects.',
      'Inspect partition checkpoints and verify the green CHAIN VALID verdict.',
      'Click Trigger EOD Reconciliation to cross-check payment_db against core_db for T+0 discrepancies.',
    ],
    expectedOutcome: 'CHAIN VALID verdict and T+0 reconciliation summary with exception tracking.',
  },
];
