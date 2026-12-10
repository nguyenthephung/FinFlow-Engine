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
  uuidv4,
} from './lib/helpers.js';

const balanceConservationCheck = new Rate('balance_conservation_check');

export const options = {
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    happy_path: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '15s', target: 30 },
        { duration: '45s', target: 30 },
        { duration: '10s', target: 0 },
      ],
      gracefulRampDown: '5s',
    },
  },
  thresholds: {
    'http_req_duration{scenario:happy_path}': ['p(95)<250', 'p(99)<500'],
    'http_req_failed{scenario:happy_path}': ['rate<0.01'],
    checks: ['rate>0.99'],
    balance_conservation_check: ['rate==1'],
  },
};

export function setup() {
  setChaosConfig('NORMAL', 0);
  const accounts = getCoreAccounts();
  const initialSumMinor = sumBalancesMinorUnits(accounts);
  console.log(`[01-happy-path] setup complete: initialSumMinor=${initialSumMinor}`);
  return { initialSumMinor };
}

export default function () {
  const fromIdx = (__VU + __ITER) % ACTIVE_ACCOUNTS.length;
  const toIdx = (fromIdx + 1) % ACTIVE_ACCOUNTS.length;
  const fromAccount = ACTIVE_ACCOUNTS[fromIdx];
  const toAccount = ACTIVE_ACCOUNTS[toIdx];

  const payload = JSON.stringify({
    fromAccount,
    toAccount,
    amount: '10000.00',
    currency: 'VND',
    description: `k6 happy-path vu=${__VU} iter=${__ITER}`,
  });

  const res = http.post(`${PAYMENT_URL}/api/v1/transfers`, payload, {
    headers: {
      'Content-Type': 'application/json',
      'Idempotency-Key': uuidv4(),
      'X-User-Id': `${DEFAULT_USER_ID}-${__VU}`,
      traceparent: buildTraceparent(),
    },
    tags: { endpoint: 'create_transfer' },
  });

  const body = safeJson(res);
  check(res, {
    'status is 200': (r) => r.status === 200,
    'transfer status is SUCCESS': () => body !== null && body.status === 'SUCCESS',
    'coreTxnId is populated': () => body !== null && Boolean(body.coreTxnId),
  });

  sleep(0.05);
}

export function teardown(data) {
  const accounts = getCoreAccounts();
  const finalSumMinor = sumBalancesMinorUnits(accounts);
  const conserved = finalSumMinor === data.initialSumMinor;
  balanceConservationCheck.add(conserved);

  console.log(
    `[01-happy-path] teardown: initialSumMinor=${data.initialSumMinor} finalSumMinor=${finalSumMinor} conserved=${conserved}`,
  );
  if (!conserved) {
    throw new Error(
      `BALANCE CONSERVATION VIOLATION: initial=${data.initialSumMinor} final=${finalSumMinor}`,
    );
  }
}
