import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import useAuthStore from '@/service/auth/auth-store';
import useEnvironmentStore from '@/service/env/environment-store';

import { ApiError, http } from './http';

function jsonResponse(status: number, body: unknown, headers: Record<string, string> = {}) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  });
}

describe('http', () => {
  const originalFetch = global.fetch;

  beforeEach(() => {
    localStorage.clear();
    useEnvironmentStore.setState({ currentEnvironment: 'development' });
    useAuthStore.setState({
      accessToken: 'opq_acc_test',
      isAuthenticated: true,
      userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-chempol', roles: ['SALES_MANAGER'] },
    });
  });

  afterEach(() => {
    global.fetch = originalFetch;
    vi.restoreAllMocks();
  });

  it('sends Authorization from the auth store and the company as X-Tenant-Id', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(200, [{ id: 'ord-1' }]));
    global.fetch = fetchMock;

    const data = await http<{ id: string }[]>('/api/v1/orders', { query: { page: 0, status: undefined } });

    expect(data).toEqual([{ id: 'ord-1' }]);
    const [url, init] = fetchMock.mock.calls[0]!;
    expect(url).toBe('http://localhost:8090/api/v1/orders?page=0');
    expect(init.method).toBe('GET');
    expect(init.headers.Authorization).toBe('Bearer opq_acc_test');
    expect(init.headers['X-Tenant-Id']).toBe('cmp-chempol');
    expect(init.headers['Idempotency-Key']).toBeUndefined();
  });

  it('adds an Idempotency-Key and JSON body to mutations, reusing a given key', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(201, { id: 'new' }));
    global.fetch = fetchMock;

    await http('/api/v1/orders', { method: 'POST', body: { a: 1 }, idempotencyKey: 'key-1' });

    const [, init] = fetchMock.mock.calls[0]!;
    expect(init.headers['Idempotency-Key']).toBe('key-1');
    expect(init.headers['Content-Type']).toBe('application/json');
    expect(init.body).toBe(JSON.stringify({ a: 1 }));
  });

  it('maps ProblemDetail to a typed ApiError', async () => {
    global.fetch = vi.fn().mockResolvedValue(
      jsonResponse(
        422,
        {
          type: 'about:blank',
          title: 'Unprocessable',
          status: 422,
          code: 'TAX_ID_TAKEN',
          detail: 'NIP jest już zarejestrowany',
          errors: [{ field: 'taxId', code: 'TAX_ID_TAKEN', message: 'zajęty' }],
          correlationId: 'corr-123',
        },
      ),
    );

    const error = await http('/api/v1/companies', { method: 'POST', body: {} }).catch((e) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({
      status: 422,
      code: 'TAX_ID_TAKEN',
      detail: 'NIP jest już zarejestrowany',
      correlationId: 'corr-123',
      errors: [{ field: 'taxId', code: 'TAX_ID_TAKEN', message: 'zajęty' }],
    });
  });

  it('takes the correlation id from the header when the body has none, and wraps network failures', async () => {
    global.fetch = vi.fn().mockResolvedValue(new Response('', { status: 503, headers: { 'X-Correlation-Id': 'hdr-9' } }));
    await expect(http('/api/v1/orders')).rejects.toMatchObject({ status: 503, code: 'HTTP_503', correlationId: 'hdr-9' });

    global.fetch = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'));
    await expect(http('/api/v1/orders')).rejects.toMatchObject({ status: 0, code: 'NETWORK_ERROR' });
  });
});
