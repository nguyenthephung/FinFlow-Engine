import crypto from 'k6/crypto';
import http from 'k6/http';
import { check } from 'k6';
import { CORE_URL, PAYMENT_URL } from './config.js';

function bytesToHex(bytes) {
  let out = '';
  for (let i = 0; i < bytes.length; i += 1) {
    out += bytes[i].toString(16).padStart(2, '0');
  }
  return out;
}

/**
 * Generates an RFC 4122 compliant UUID v4 using k6/crypto (zero external dependencies).
 */
export function uuidv4() {
  const bytes = new Uint8Array(crypto.randomBytes(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = bytesToHex(bytes);
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

/**
 * Builds a W3C Trace Context header: 00-{32-hex traceId}-{16-hex spanId}-01
 */
export function buildTraceparent() {
  const traceId = bytesToHex(new Uint8Array(crypto.randomBytes(16)));
  const spanId = bytesToHex(new Uint8Array(crypto.randomBytes(8)));
  return `00-${traceId}-${spanId}-01`;
}

/**
 * Updates mock-core-esb chaos configuration via POST /chaos/config.
 */
export function setChaosConfig(mode, delayMs = 0) {
  const res = http.post(
    `${CORE_URL}/chaos/config`,
    JSON.stringify({ mode, delayMs }),
    {
      headers: {
        'Content-Type': 'application/json',
        traceparent: buildTraceparent(),
      },
      tags: { endpoint: 'chaos_config' },
    },
  );
  check(res, {
    [`chaos config set to ${mode} (${delayMs}ms)`]: (r) => r.status === 200,
  });
  return res;
}

/**
 * Fetches all core accounts from mock-core-esb (GET /core/accounts).
 */
export function getCoreAccounts() {
  const res = http.get(`${CORE_URL}/core/accounts`, {
    headers: { Accept: 'application/json' },
    tags: { endpoint: 'core_accounts' },
  });
  if (res.status !== 200) {
    throw new Error(`Failed to fetch core accounts: HTTP ${res.status} ${res.body}`);
  }
  return JSON.parse(res.body);
}

/**
 * Converts a decimal amount string/number into exact integer minor units (x100) without float drift.
 */
export function toMinorUnits(raw) {
  const str = String(raw).trim();
  const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(str);
  if (!match) {
    throw new Error(`Invalid decimal balance value: ${raw}`);
  }
  const sign = match[1] === '-' ? -1 : 1;
  const whole = Number.parseInt(match[2], 10);
  const frac = Number.parseInt((match[3] || '').padEnd(2, '0').slice(0, 2), 10);
  return sign * (whole * 100 + frac);
}

/**
 * Sums all account balances in exact integer minor units (cents).
 */
export function sumBalancesMinorUnits(accounts) {
  let total = 0;
  for (let i = 0; i < accounts.length; i += 1) {
    total += toMinorUnits(accounts[i].balance);
  }
  return total;
}

/**
 * Finds one account's balance in exact integer minor units.
 */
export function getAccountBalanceMinorUnits(accounts, accountNo) {
  const found = accounts.find((a) => a.accountNo === accountNo);
  if (!found) {
    throw new Error(`Account not found in mock-core-esb: ${accountNo}`);
  }
  return toMinorUnits(found.balance);
}

/**
 * Triggers payment-service Reconciler manual cycle (POST /api/v1/reconciler/run-once).
 */
export function triggerReconcilerRunOnce() {
  return http.post(`${PAYMENT_URL}/api/v1/reconciler/run-once`, null, {
    headers: {
      'X-Operator-Id': 'k6-chaos-teardown',
      traceparent: buildTraceparent(),
    },
    tags: { endpoint: 'reconciler_run_once' },
  });
}

/**
 * Safely parses JSON response body, returning null if invalid.
 */
export function safeJson(res) {
  try {
    return JSON.parse(res.body);
  } catch {
    return null;
  }
}
