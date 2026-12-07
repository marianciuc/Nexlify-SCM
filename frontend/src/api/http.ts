/**
 * The one fetch wrapper for the gateway (design C-2, frontend note 14 §5).
 * - base URL: `VITE_API_URL`; in dev the environment switcher may override it;
 * - `Authorization` from the auth store (never from localStorage);
 * - no `X-Tenant-Id`: the tenant comes from the token (ADR-024); the gateway strips client identity headers;
 * - `Idempotency-Key` on every mutation (generate once per click and pass it again on retry);
 * - RFC 7807 ProblemDetail → typed {@link ApiError}.
 */
import useAuthStore from '@/service/auth/auth-store';
import useEnvironmentStore from '@/service/env/environment-store';

export interface ApiFieldError {
  field?: string;
  code?: string;
  message: string;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly detail: string;
  readonly errors: ApiFieldError[];
  readonly correlationId?: string;
  /** Every ProblemDetail field except the standard ones (e.g. `limit`, `max`, `current` of PLAN_LIMIT_EXCEEDED). */
  readonly extra: Record<string, unknown>;

  constructor(init: {
    status: number;
    code: string;
    detail: string;
    errors?: ApiFieldError[];
    correlationId?: string;
    extra?: Record<string, unknown>;
  }) {
    super(init.detail || init.code);
    this.name = 'ApiError';
    this.status = init.status;
    this.code = init.code;
    this.detail = init.detail;
    this.errors = init.errors ?? [];
    this.correlationId = init.correlationId;
    this.extra = init.extra ?? {};
  }
}

const STANDARD_PROBLEM_FIELDS = new Set([
  'type', 'title', 'status', 'detail', 'instance', 'code', 'errorCode', 'message', 'errors', 'correlationId', 'traceId',
]);

function extraFields(body: Record<string, unknown>): Record<string, unknown> {
  return Object.fromEntries(Object.entries(body).filter(([key]) => !STANDARD_PROBLEM_FIELDS.has(key)));
}

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError;
}

type QueryValue = string | number | boolean | null | undefined;

export interface HttpOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  query?: Record<string, QueryValue | QueryValue[]>;
  body?: unknown;
  headers?: Record<string, string>;
  /** Mutations only; generated when omitted. Reuse the same key when retrying the same user action. */
  idempotencyKey?: string;
  signal?: AbortSignal;
  /** Send Authorization / tenant headers (default true). */
  auth?: boolean;
}

export function newIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) return crypto.randomUUID();
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`;
}

export function apiBaseUrl(): string {
  const fromEnv = import.meta.env.VITE_API_URL as string | undefined;
  if (import.meta.env.DEV) {
    // Dev-only environment switcher (note 14 §3: no runtime host switching in production builds).
    const env = useEnvironmentStore.getState();
    if (env.currentEnvironment === 'custom' || !fromEnv) return env.getBaseUrl();
  }
  return fromEnv ?? '';
}

function buildUrl(path: string, query?: HttpOptions['query']): string {
  const url = `${apiBaseUrl().replace(/\/$/, '')}${path.startsWith('/') ? path : `/${path}`}`;
  if (!query) return url;
  const params = new URLSearchParams();
  for (const [key, raw] of Object.entries(query)) {
    for (const value of Array.isArray(raw) ? raw : [raw]) {
      if (value !== undefined && value !== null && value !== '') params.append(key, String(value));
    }
  }
  const qs = params.toString();
  return qs ? `${url}?${qs}` : url;
}

async function toApiError(response: Response): Promise<ApiError> {
  const headerCorrelation = response.headers.get('X-Correlation-Id') ?? response.headers.get('X-Request-Id') ?? undefined;
  let body: Record<string, unknown> = {};
  try {
    const text = await response.text();
    body = text ? (JSON.parse(text) as Record<string, unknown>) : {};
  } catch {
    body = {};
  }
  const rawErrors = Array.isArray(body.errors) ? body.errors : [];
  return new ApiError({
    status: response.status,
    code: String(body.code ?? body.errorCode ?? body.title ?? `HTTP_${response.status}`),
    detail: String(body.detail ?? body.message ?? response.statusText ?? ''),
    errors: rawErrors.map((item) => {
      const e = (item ?? {}) as Record<string, unknown>;
      return {
        field: e.field !== undefined ? String(e.field) : e.pointer !== undefined ? String(e.pointer) : undefined,
        code: e.code !== undefined ? String(e.code) : undefined,
        message: String(e.message ?? e.detail ?? e.code ?? ''),
      };
    }),
    correlationId: (body.correlationId as string | undefined) ?? (body.traceId as string | undefined) ?? headerCorrelation,
    extra: extraFields(body),
  });
}

async function send(path: string, options: HttpOptions): Promise<Response> {
  const method = options.method ?? (options.body !== undefined ? 'POST' : 'GET');
  const headers: Record<string, string> = { Accept: 'application/json, application/problem+json', ...options.headers };
  // multipart (FormData): the browser sets Content-Type with the boundary
  const form = typeof FormData !== 'undefined' && options.body instanceof FormData;
  if (options.body !== undefined && !form) headers['Content-Type'] = 'application/json';
  if (method !== 'GET') headers['Idempotency-Key'] = options.idempotencyKey ?? newIdempotencyKey();
  if (options.auth !== false) {
    const { accessToken } = useAuthStore.getState();
    if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
  }
  try {
    return await fetch(buildUrl(path, options.query), {
      method,
      headers,
      body: form ? (options.body as FormData) : options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: options.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error;
    throw new ApiError({ status: 0, code: 'NETWORK_ERROR', detail: error instanceof Error ? error.message : 'Network error' });
  }
}

export async function http<T = unknown>(path: string, options: HttpOptions = {}): Promise<T> {
  // Keep the same idempotency key across the 401 → refresh → retry cycle.
  const opts = { ...options };
  if ((opts.method ?? (opts.body !== undefined ? 'POST' : 'GET')) !== 'GET') {
    opts.idempotencyKey = opts.idempotencyKey ?? newIdempotencyKey();
  }
  let response = await send(path, opts);
  if (response.status === 401 && opts.auth !== false) {
    const refreshed = await useAuthStore.getState().refreshToken();
    if (refreshed) response = await send(path, opts);
  }
  if (!response.ok) throw await toApiError(response);
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

/** Binary GET (PDF, CSV file) with the same auth / 401-refresh handling as `http`. */
export async function httpBlob(
  path: string,
  options: Omit<HttpOptions, 'method' | 'body'> & { method?: 'GET' | 'POST'; body?: unknown } = {}
): Promise<Blob> {
  const opts: HttpOptions = {
    ...options,
    method: options.method ?? 'GET',
    headers: { Accept: '*/*', ...options.headers },
  };
  let response = await send(path, opts);
  if (response.status === 401 && opts.auth !== false) {
    const refreshed = await useAuthStore.getState().refreshToken();
    if (refreshed) response = await send(path, opts);
  }
  if (!response.ok) throw await toApiError(response);
  return response.blob();
}

/** File name of a `Content-Disposition` header (`filename*=UTF-8''…` wins over `filename="…"`), or null. */
export function fileNameOf(disposition: string | null): string | null {
  if (!disposition) return null;
  const extended = /filename\*\s*=\s*UTF-8''([^;]+)/i.exec(disposition);
  if (extended) {
    try {
      return decodeURIComponent(extended[1]!.trim());
    } catch {
      /* fall through to the plain form */
    }
  }
  const plain = /filename\s*=\s*"?([^";]+)"?/i.exec(disposition);
  return plain ? plain[1]!.trim() : null;
}

/** Binary GET like {@link httpBlob}, with the file name the server chose (`Content-Disposition`) and the response headers. */
export async function httpDownload(
  path: string,
  options: Omit<HttpOptions, 'method' | 'body'> = {}
): Promise<{ blob: Blob; fileName: string | null; headers: Headers }> {
  const opts: HttpOptions = { ...options, method: 'GET', headers: { Accept: '*/*', ...options.headers } };
  let response = await send(path, opts);
  if (response.status === 401 && opts.auth !== false) {
    const refreshed = await useAuthStore.getState().refreshToken();
    if (refreshed) response = await send(path, opts);
  }
  if (!response.ok) throw await toApiError(response);
  return { blob: await response.blob(), fileName: fileNameOf(response.headers.get('Content-Disposition')), headers: response.headers };
}

/** Saves a blob under a file name (a temporary `<a download>`; the object URL is released afterwards). */
export function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

/** Spring `Page<T>` or a bare array → array. */
export function pageContent<T>(response: { content?: T[] } | T[] | null | undefined): T[] {
  if (Array.isArray(response)) return response;
  return response?.content ?? [];
}
