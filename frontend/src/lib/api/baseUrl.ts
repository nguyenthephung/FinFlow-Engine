const RAW_API_BASE = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.trim() ?? '';
const NORMALIZED_API_BASE = RAW_API_BASE.replace(/\/+$/, '');

/**
 * Resolves a relative API path against VITE_API_BASE_URL when configured
 * (e.g. Cloudflare Pages / Vercel -> Caddy HTTPS backend on OCI).
 * When unset (local Vite dev), returns the relative path so Vite's proxy handles it.
 */
export function resolveApiUrl(path: string): string {
  if (/^https?:\/\//i.test(path)) {
    return path;
  }
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  return NORMALIZED_API_BASE ? `${NORMALIZED_API_BASE}${normalizedPath}` : normalizedPath;
}

/**
 * Resolves the STOMP WebSocket URL from VITE_API_BASE_URL (http->ws, https->wss)
 * or falls back to the current browser host.
 */
export function resolveWsUrl(path = '/ws'): string {
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  if (NORMALIZED_API_BASE) {
    const parsed = new URL(NORMALIZED_API_BASE);
    const wsProtocol = parsed.protocol === 'https:' ? 'wss:' : 'ws:';
    return `${wsProtocol}//${parsed.host}${normalizedPath}`;
  }
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${protocol}//${window.location.host}${normalizedPath}`;
}
