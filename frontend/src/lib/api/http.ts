import type { ApiResult, ProblemDetail } from '../../types/api';
import { generateTraceContext } from '../trace';
import { resolveApiUrl } from './baseUrl';

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  headers?: Record<string, string>;
  body?: unknown;
  signal?: AbortSignal;
}

export async function apiRequest<T>(
  url: string,
  options: RequestOptions = {},
): Promise<ApiResult<T>> {
  const trace = generateTraceContext();
  const headers: Record<string, string> = {
    Accept: 'application/json, application/problem+json',
    traceparent: trace.traceparent,
    ...(options.headers ?? {}),
  };

  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }

  const startedAt = performance.now();

  try {
    const response = await fetch(resolveApiUrl(url), {
      method: options.method ?? 'GET',
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: options.signal,
    });

    const durationMs = performance.now() - startedAt;
    const responseTraceId =
      response.headers.get('X-Trace-Id') ??
      extractTraceIdFromTraceparent(response.headers.get('traceparent')) ??
      trace.traceId;

    const idempotentReplayed =
      response.headers.get('X-Idempotent-Replayed')?.toLowerCase() === 'true';

    const retryAfterRaw = response.headers.get('Retry-After');
    const retryAfterParsed = retryAfterRaw ? Number.parseInt(retryAfterRaw, 10) : Number.NaN;
    const retryAfterSeconds = Number.isFinite(retryAfterParsed) ? retryAfterParsed : null;

    const rawText = await response.text();
    let parsed: unknown = null;
    if (rawText.length > 0) {
      try {
        parsed = JSON.parse(rawText);
      } catch {
        parsed = null;
      }
    }

    if (response.ok) {
      return {
        ok: true,
        status: response.status,
        data: parsed as T,
        problem: null,
        durationMs,
        traceId: responseTraceId,
        idempotentReplayed,
        retryAfterSeconds,
      };
    }

    const problem: ProblemDetail =
      parsed && typeof parsed === 'object'
        ? (parsed as ProblemDetail)
        : {
            title: response.statusText || `HTTP ${response.status}`,
            status: response.status,
            detail: rawText || `Request failed with status ${response.status}`,
            code: `HTTP_${response.status}`,
          };

    return {
      ok: false,
      status: response.status,
      data: null,
      problem,
      durationMs,
      traceId: responseTraceId,
      idempotentReplayed,
      retryAfterSeconds,
    };
  } catch (error) {
    const durationMs = performance.now() - startedAt;
    const message = error instanceof Error ? error.message : 'Network error';
    return {
      ok: false,
      status: 0,
      data: null,
      problem: {
        title: 'Service unreachable',
        status: 0,
        detail: message,
        code: 'NETWORK_ERROR',
      },
      durationMs,
      traceId: trace.traceId,
      idempotentReplayed: false,
      retryAfterSeconds: null,
    };
  }
}

function extractTraceIdFromTraceparent(header: string | null): string | null {
  if (!header) return null;
  const parts = header.split('-');
  return parts.length >= 2 && parts[1].length === 32 ? parts[1] : null;
}
