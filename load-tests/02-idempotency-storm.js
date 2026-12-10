import exec from 'k6/execution';
import http from 'k6/http';
import { check } from 'k6';
import { Rate } from 'k6/metrics';
import { DEFAULT_USER_ID, PAYMENT_URL } from './lib/config.js';
import {
  buildTraceparent,
  getAccountBalanceMinorUnits,
  getCoreAccounts,
  safeJson,
  setChaosConfig,
  toMinorUnits,
  uuidv4,
} from './lib/helpers.js';

const WAVES = 10;
const CONCURRENT_VUS = 20;
const FROM_ACCOUNT = '1000000001';
const TO_ACCOUNT = '1000000002';
const TRANSFER_AMOUNT = '50000.00';

const unexpectedStatusRate = new Rate('unexpected_status_rate');
const zeroDuplicateDebitCheck = new Rate('zero_duplicate_debit_check');

// 200 OK (primary or replay) and 409 Conflict (IDEMPOTENCY_IN_PROGRESS) are both expected outcomes
http.setResponseCallback(http.expectedStatuses(200, 409));

export const options = {
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    idempotency_storm: {
      executor: 'per-vu-iterations',
      vus: CONCURRENT_VUS,
      iterations: WAVES,
      maxDuration: '2m',
    },
  },
  thresholds: {
    http_req_duration: ['p(99)<800'],
    unexpected_status_rate: ['rate==0'],
    zero_duplicate_debit_check: ['rate==1'],
  },
};

export function setup() {
  setChaosConfig('NORMAL', 0);

  const sharedKeys = [];
  for (let i = 0; i < WAVES; i += 1) {
    sharedKeys.push(uuidv4());
  }

  const accounts = getCoreAccounts();
  const initialFromBalanceMinor = getAccountBalanceMinorUnits(accounts, FROM_ACCOUNT);

  console.log(
    `[02-idempotency-storm] setup complete: waves=${WAVES} vus=${CONCURRENT_VUS} initialFromBalanceMinor=${initialFromBalanceMinor}`,
  );
  return { sharedKeys, initialFromBalanceMinor };
}

export default function (data) {
  const waveIdx = exec.vu.iterationInScenario;
  const idemKey = data.sharedKeys[waveIdx];

  const payload = JSON.stringify({
    fromAccount: FROM_ACCOUNT,
    toAccount: TO_ACCOUNT,
    amount: TRANSFER_AMOUNT,
    currency: 'VND',
    description: `k6 idempotency storm wave=${waveIdx}`,
  });

  const res = http.post(`${PAYMENT_URL}/api/v1/transfers`, payload, {
    headers: {
      'Content-Type': 'application/json',
      'Idempotency-Key': idemKey,
      'X-User-Id': DEFAULT_USER_ID,
      traceparent: buildTraceparent(),
    },
    tags: { endpoint: 'create_transfer', wave: String(waveIdx) },
  });

  const isAllowed = res.status === 200 || res.status === 409;
  unexpectedStatusRate.add(!isAllowed);

  const body = safeJson(res);
  check(res, {
    'status is 200 or 409': () => isAllowed,
    '200 response has SUCCESS status': () =>
      res.status !== 200 || (body !== null && body.status === 'SUCCESS'),
  });
}

export function teardown(data) {
  const accounts = getCoreAccounts();
  const finalFromBalanceMinor = getAccountBalanceMinorUnits(accounts, FROM_ACCOUNT);
  const actualDeltaMinor = data.initialFromBalanceMinor - finalFromBalanceMinor;
  const expectedDeltaMinor = WAVES * toMinorUnits(TRANSFER_AMOUNT);
  const exactOnce = actualDeltaMinor === expectedDeltaMinor;

  zeroDuplicateDebitCheck.add(exactOnce);

  console.log(
    `[02-idempotency-storm] teardown: expectedDeltaMinor=${expectedDeltaMinor} actualDeltaMinor=${actualDeltaMinor} zeroDuplicateDebit=${exactOnce}`,
  );
  if (!exactOnce) {
    throw new Error(
      `DUPLICATE DEBIT DETECTED: expectedDelta=${expectedDeltaMinor} actualDelta=${actualDeltaMinor}`,
    );
  }
}
