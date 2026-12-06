import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { useUserLabel } from './user-label';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));

const ME = '11111111-1111-4111-8111-111111111111';
const OTHER = '22222222-2222-4222-8222-222222abcd12';

const wrapper = ({ children }: { children: React.ReactNode }) => (
  <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
    {children}
  </QueryClientProvider>
);

beforeAll(() => initTestI18n('pl'));
beforeEach(() =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: ME, email: 'jan@example.com', firstName: 'Jan', lastName: 'Kowalski', companyId: 'c', roles: ['WAREHOUSE_SUPERVISOR'] },
  })
);

describe('useUserLabel', () => {
  it('never shows a raw user id', () => {
    const { result } = renderHook(() => useUserLabel(), { wrapper });
    expect(result.current(OTHER)).toBe('Użytkownik #cd12');
    expect(result.current(OTHER)).not.toContain(OTHER);
  });

  it('translates the platform actor SYSTEM instead of showing it raw', () => {
    const { result } = renderHook(() => useUserLabel(), { wrapper });
    expect(result.current('SYSTEM')).toBe('System');
  });

  it('shows the own name, an e-mail as it is, and a dash for nothing', () => {
    const { result } = renderHook(() => useUserLabel(), { wrapper });
    expect(result.current(ME)).toBe('Jan Kowalski');
    expect(result.current('anna@example.com')).toBe('anna@example.com');
    expect(result.current(null)).toBe('—');
  });

  it('reads the name from the company directory for every role (an operator too)', async () => {
    useAuthStore.setState({
      isAuthenticated: true,
      userData: { id: ME, email: 'o@example.com', firstName: 'Olek', lastName: 'Operator', companyId: 'c', roles: ['WAREHOUSE_OPERATOR'] },
    });
    const fetchMock = vi.fn(async (..._args: unknown[]) =>
      new Response(JSON.stringify([{ id: OTHER, name: 'Anna Nowak' }]), { status: 200, headers: { 'Content-Type': 'application/json' } })
    );
    vi.stubGlobal('fetch', fetchMock);
    const { result } = renderHook(() => useUserLabel(), { wrapper });
    await waitFor(() => expect(result.current(OTHER)).toBe('Anna Nowak'));
    expect(String(fetchMock.mock.calls[0]![0])).toContain('/api/v1/companies/me/users/directory');
  });
});
afterEach(() => vi.unstubAllGlobals());
