import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import * as React from 'react';

import useAuthStore from '@/service/auth/auth-store';

export const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

export const signIn = (roles: string[], companyCapabilities: string[] = ['BUY', 'SELL']) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: 'u@firma.pl', firstName: '', lastName: '', companyId: 'cmp-nowak', roles, companyCapabilities },
  });

export function Providers({ children }: { children: React.ReactNode }) {
  const [client] = React.useState(() => new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }));
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

export interface Call {
  url: string;
  method: string;
  body: Record<string, unknown> | null;
}

/** Records every fetch and answers through `handler` (`undefined` → 404). */
export function stubFetch(handler: (call: Call) => Response | undefined | Promise<Response | undefined>): Call[] {
  const calls: Call[] = [];
  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const call: Call = { url: String(input), method: init?.method ?? 'GET', body: init?.body ? (JSON.parse(String(init.body)) as Record<string, unknown>) : null };
    calls.push(call);
    return (await handler(call)) ?? json(404, {});
  }) as typeof fetch;
  return calls;
}
