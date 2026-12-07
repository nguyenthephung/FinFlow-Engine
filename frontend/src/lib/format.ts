import type { NumericString } from '../types/api';

const VND_INT_FORMATTER = new Intl.NumberFormat('vi-VN', {
  maximumFractionDigits: 0,
});

/**
 * Formats a monetary value (string or JSON number) as VND without JS float arithmetic.
 * Preserves fractional digits only if non-zero (e.g. ".50"), otherwise clean VND format.
 */
export function formatVnd(value: NumericString | null | undefined): string {
  if (value === null || value === undefined || value === '') {
    return '—';
  }
  const raw = String(value).trim().replace(/,/g, '');
  const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(raw);
  if (!match) {
    return `${raw} VND`;
  }
  const [, sign, intPart, fracPart] = match;
  const formattedInt = VND_INT_FORMATTER.format(BigInt(intPart));
  const trimmedFrac = fracPart ? fracPart.replace(/0+$/, '') : '';
  if (trimmedFrac.length > 0) {
    return `${sign}${formattedInt}.${trimmedFrac} VND`;
  }
  return `${sign}${formattedInt} VND`;
}

/**
 * Parses a decimal string into integer minor units (x100) using BigInt — zero float math.
 */
export function parseAmountMinorUnits(raw: string): bigint | null {
  const cleaned = raw.trim().replace(/,/g, '');
  const match = /^(\d+)(?:\.(\d{1,2}))?$/.exec(cleaned);
  if (!match) {
    return null;
  }
  const intPart = BigInt(match[1]);
  const fracPadded = (match[2] ?? '').padEnd(2, '0');
  return intPart * 100n + BigInt(fracPadded);
}

export const MAKER_CHECKER_THRESHOLD_MINOR = 50_000_000_00n; // 50,000,000.00 VND

export function exceedsMakerCheckerThreshold(rawAmount: string): boolean {
  const minor = parseAmountMinorUnits(rawAmount);
  return minor !== null && minor > MAKER_CHECKER_THRESHOLD_MINOR;
}

/**
 * Sums multiple decimal amounts using exact BigInt minor units (zero float arithmetic)
 * and formats the total in VND.
 */
export function sumAmountsVnd(values: Array<NumericString | null | undefined>): string {
  let totalMinor = 0n;
  for (const val of values) {
    if (val === null || val === undefined || val === '') continue;
    const minor = parseAmountMinorUnits(String(val));
    if (minor !== null) {
      totalMinor += minor;
    }
  }
  const whole = totalMinor / 100n;
  const frac = totalMinor % 100n;
  const formattedWhole = VND_INT_FORMATTER.format(whole);
  if (frac > 0n) {
    const fracStr = frac.toString().padStart(2, '0').replace(/0+$/, '');
    return `${formattedWhole}.${fracStr} VND`;
  }
  return `${formattedWhole} VND`;
}

/**
 * Formats an exact BigInt minor-unit value (x100) as VND, supporting negative deltas.
 */
export function formatMinorUnitsVnd(minorUnits: bigint): string {
  const isNegative = minorUnits < 0n;
  const abs = isNegative ? -minorUnits : minorUnits;
  const whole = abs / 100n;
  const frac = abs % 100n;
  const formattedWhole = VND_INT_FORMATTER.format(whole);
  const sign = isNegative ? '-' : '';
  if (frac > 0n) {
    const fracStr = frac.toString().padStart(2, '0').replace(/0+$/, '');
    return `${sign}${formattedWhole}.${fracStr} VND`;
  }
  return `${sign}${formattedWhole} VND`;
}

/**
 * Masks an account number per Rule 7 (PII masking), showing only last 4 characters.
 */
export function maskAccount(accountNo: string | null | undefined, reveal = false): string {
  if (!accountNo) return '—';
  if (reveal) return accountNo;
  if (accountNo.length <= 4) return accountNo;
  return `****${accountNo.slice(-4)}`;
}

export function middleTruncate(value: string, head = 6, tail = 4): string {
  if (value.length <= head + tail + 3) {
    return value;
  }
  return `${value.slice(0, head)}...${value.slice(-tail)}`;
}

export function formatTimestamp(iso: string | null | undefined): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleTimeString('en-GB', {
    hour12: false,
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  const t = formatTimestamp(iso);
  return `${y}-${m}-${d} ${t}`;
}

export function formatMs(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || Number.isNaN(ms)) return '—';
  return `${Math.round(ms)} ms`;
}

export function diffMs(startIso: string | null | undefined, endIso: string | null | undefined): number | null {
  if (!startIso || !endIso) return null;
  const s = new Date(startIso).getTime();
  const e = new Date(endIso).getTime();
  if (Number.isNaN(s) || Number.isNaN(e)) return null;
  return Math.max(0, e - s);
}

export function todayUtcIsoDate(): string {
  return new Date().toISOString().slice(0, 10);
}
