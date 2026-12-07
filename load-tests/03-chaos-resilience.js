import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate } from 'k6/metrics';
import { ACTIVE_ACCOUNTS, DEFAULT_USER_ID, PAYMENT_URL } from './lib/config.js';
import {
  buildTraceparent,
  getCoreAccounts,
  safeJson,
  setChaosConfig,
  sumBalancesMinorUnits,
  triggerReconcilerRunOnce,
  uuidv4,
} from './lib/helpers.js';

const phaseASuccessRate = new Rate('phase_a_success_rate');
const phaseBPendingVerifyRate = new Rate('phase_b_pending_verify_rate');
const phaseCStatus503Rate = new Rate('phase_c_status_503_rate');
const balanceConservationCheck = new Rate('balance_conservation_check');

export const options = {
  scenarios: {
    // Phase A (0s-15s): HIGH_LATENCY 1200ms — HikariCP pool isolation
    phase_a_setup: {
      executor: 'shared-iterations',
      vus: 1,
      iterations: 1,
      startTime: '0s',
      exec: 'setupPhaseA',
    },
    phase_a_high_latency: {
      executor: 'constant-vus',
      vus: 10,
      duration: '14s',
      startTime: '1s',
      exec: 'runPhaseA',
    },

    // Phase B (15s-30s): TIMEOUT_AFTER_DEBIT 4500ms — Rule 3 (202 PENDING_VERIFY)
    phase_b_setup: {
      executor: 'shared-iterations',
      vus: 1,
      iterations: 1,
      startTime: '15s',
      exec: 'setupPhaseB',
    },
    phase_b_timeout_after_debit: {
      executor: 'constant-vus',
      vus: 5,
      duration: '14s',
      startTime: '16s',
      exec: 'runPhaseB',
    },

    // Phase C (30s-45s): CORE_DOWN — Circuit Breaker OPEN fast-fail 503 + Retry-After
    phase_c_setup: {
      executor: 'shared-iterations',
      vus: 1,
      iterations: 1,
      startTime: '30s',
      exec: 'setupPhaseC',
    },
    phase_c_core_down: {
      executor: 'constant-vus',
      vus: 10,
      duration: '12s',
      startTime: '33s',
      exec: 'runPhaseC',
    },
  },
  thresholds: {
    phase_a_success_rate: ['rate>0.95'],
    phase_b_pending_verify_rate: ['rate>0.95'],
    'http_req_duration{phase:core_down_open}': ['p(95)<100', 'p(99)<250'],
    phase_c_status_503_rate: ['rate>0.95'],
    balance_conservation_check: ['rate==1'],
  },
};

function sendTransfer(tagPhase, amount = '10000.00', timeout = '10s') {
  const fromIdx = (__VU + __ITER) % ACTIVE_ACCOUNTS.length;
  const toIdx = (fromIdx + 1) % ACTIVE_ACCOUNTS.length;
  const payload = JSON.stringify({
    fromAccount: ACTIVE_ACCOUNTS[fromIdx],
    toAccount: ACTIVE_ACCOUNTS[toIdx],
    amount,
    currency: 'VND',
    description: `k6 chaos phase=${tagPhase}`,
  });

  return http.post(`${PAYMENT_URL}/api/v1/transfers`, payload, {
    headers: {
      'Content-Type': 'application/json',
      'Idempotency-Key': uuidv4(),
      'X-User-Id': `${DEFAULT_USER_ID}-${__VU}`,
      traceparent: buildTraceparent(),
    },
    timeout,
    tags: { phase: tagPhase },
  });
}

export function setup() {
  setChaosConfig('NORMAL', 0);
  const accounts = getCoreAccounts();
  const initialSumMinor = sumBalancesMinorUnits(accounts);
  console.log(`[03-chaos-resilience] setup: initialSumMinor=${initialSumMinor}`);
  return { initialSumMinor };
}

export function setupPhaseA() {
  setChaosConfig('HIGH_LATENCY', 1200);
}

export function runPhaseA() {
  const res = sendTransfer('high_latency', '10000.00', '10s');
  const body = safeJson(res);
  const ok = res.status === 200 && body !== null && body.status === 'SUCCESS';
  phaseASuccessRate.add(ok);

  check(res, {
    '[Phase A] HIGH_LATENCY returns 200 SUCCESS': () => ok,
  });
}

export function setupPhaseB() {
  setChaosConfig('TIMEOUT_AFTER_DEBIT', 4500);
}

export function runPhaseB() {
  const res = sendTransfer('timeout_after_debit', '10000.00', '10s');
  const body = safeJson(res);
  const isPendingVerify =
    res.status === 202 && body !== null && body.status === 'PENDING_VERIFY';
  phaseBPendingVerifyRate.add(isPendingVerify);

  check(res, {
    '[Phase B] TIMEOUT_AFTER_DEBIT returns 202 PENDING_VERIFY (never FAILED)': () =>
      isPendingVerify,
  });
}

export function setupPhaseC() {
  setChaosConfig('CORE_DOWN', 0);
  // Prime Resilience4j Circuit Breaker sliding window (10 calls) so steady-state Phase C hits OPEN
  for (let i = 0; i < 10; i += 1) {
    sendTransfer('core_down_prime', '10000.00', '5s');
  }
}

export function runPhaseC() {
  const res = sendTransfer('core_down_open', '10000.00', '5s');
  const retryAfter = res.headers['Retry-After'] || res.headers['retry-after'];
  const is503 = res.status === 503 && Boolean(retryAfter);
  phaseCStatus503Rate.add(is503);

  check(res, {
    '[Phase C] CORE_DOWN returns 503 with Retry-After': () => is503,
  });

  sleep(0.05);
}

export function teardown(data) {
  // Phase D: Restore NORMAL and run Reconciler cycles to recover PENDING_VERIFY transfers
  setChaosConfig('NORMAL', 0);

  for (let attempt = 1; attempt <= 3; attempt += 1) {
    const recRes = triggerReconcilerRunOnce();
    console.log(
      `[03-chaos-resilience] reconciler attempt=${attempt} status=${recRes.status} body=${recRes.body}`,
    );
    sleep(2);
  }

  const accounts = getCoreAccounts();
  const finalSumMinor = sumBalancesMinorUnits(accounts);
  const conserved = finalSumMinor === data.initialSumMinor;
  balanceConservationCheck.add(conserved);

  console.log(
    `[03-chaos-resilience] teardown: initialSumMinor=${data.initialSumMinor} finalSumMinor=${finalSumMinor} conserved=${conserved}`,
  );
  if (!conserved) {
    throw new Error(
      `BALANCE CONSERVATION VIOLATION AFTER CHAOS: initial=${data.initialSumMinor} final=${finalSumMinor}`,
    );
  }
}
