export const PAYMENT_URL = __ENV.PAYMENT_URL || 'http://localhost:8081';
export const CORE_URL = __ENV.CORE_URL || 'http://localhost:8082';

// Seeded ACTIVE accounts from V2__seed_core_accounts.sql
export const ACTIVE_ACCOUNTS = [
  '1000000001',
  '1000000002',
  '1000000003',
  '1000000004',
  '1000000005',
];

export const DEFAULT_USER_ID = __ENV.USER_ID || 'k6-load-user';
