import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { setFixturesOverride } from '@/api/fixtures-mode';
import { ROLES, canOpenPath, toAccessSubject } from '@/lib/access';
import useAuthStore from '@/service/auth/auth-store';
import useEnvironmentStore from '@/service/env/environment-store';

import { DEMO_ROLES, applyDemoPersona } from './DemoRoleBar';

function nipValid(nip: string): boolean {
  const weights = [6, 5, 7, 2, 3, 4, 5, 6, 7];
  const digits = nip.split('').map(Number);
  return digits.length === 10 && weights.reduce((sum, w, i) => sum + w * digits[i]!, 0) % 11 === digits[9];
}

describe('DemoRoleBar personas', () => {
  const originalFetch = global.fetch;

  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    useAuthStore.getState().clearAuth();
  });

  afterEach(() => {
    global.fetch = originalFetch;
    vi.restoreAllMocks();
    setFixturesOverride(null);
    useAuthStore.getState().clearAuth();
  });

  it('defines one persona per role set with canonical roles only', () => {
    expect(DEMO_ROLES.map((r) => r.id)).toEqual([
      'buyer', 'owner', 'seller', 'warehouse', 'planner', 'driver', 'verifier', 'catalog', 'finance',
    ]);
    for (const persona of DEMO_ROLES) {
      expect(persona.roles.length).toBeGreaterThan(0);
      persona.roles.forEach((role) => expect(ROLES).toContain(role));
      expect(nipValid(persona.company.nip)).toBe(true);
    }
  });

  it('every persona may open its own target route', () => {
    for (const persona of DEMO_ROLES) {
      const subject = toAccessSubject({
        id: `usr-${persona.id}`,
        roles: persona.roles,
        companyCapabilities: persona.company.capabilities,
      });
      expect(canOpenPath(subject, persona.targetRoute), persona.id).toBe(true);
    }
  });

  it('fixture mode: switching persona starts a token-less session and sets the tenant', async () => {
    setFixturesOverride(true);
    const buyer = DEMO_ROLES[0]!;
    await applyDemoPersona(buyer);

    expect(useEnvironmentStore.getState().currentTenant.name).toBe('Hurtownia Bracia Nowak Sp. j.');
    const state = useAuthStore.getState();
    expect(state.userData?.roles).toEqual(['PURCHASER']);
    expect(state.userData?.companyCapabilities).toEqual(['BUY']);
    expect(state.isAuthenticated).toBe(true);
    expect(state.accessToken).toBeNull();
    expect(Object.keys(localStorage).filter((key) => /token|user_data/i.test(key))).toEqual([]);
  });

  it('live mode: switching persona performs a real login with the seeded demo account', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          access_token: 'opq_acc_live',
          refresh_token: 'opq_ref_live',
          expires_in: 900,
          token_type: 'Bearer',
          user: { id: '10000000-0000-0000-0000-000000000012', email: 'purchaser@baltyk.pl', roles: ['PURCHASER'] },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
    );
    global.fetch = fetchMock;

    await applyDemoPersona(DEMO_ROLES[0]!);

    const [url, init] = fetchMock.mock.calls[0]!;
    expect(String(url)).toContain('/api/v1/auth/login');
    expect(JSON.parse(init.body)).toEqual({ email: 'purchaser@baltyk.pl', password: 'Demo1234!' });
    expect(useAuthStore.getState().accessToken).toBe('opq_acc_live');
    expect(JSON.stringify(localStorage)).not.toMatch(/opq_|opq_demo_token/);
  });

  it('live mode: a rejected demo login leaves the user signed out', async () => {
    global.fetch = vi.fn().mockResolvedValue(new Response('{"code":"INVALID_CREDENTIALS"}', { status: 401 }));
    await expect(applyDemoPersona(DEMO_ROLES[2]!)).rejects.toMatchObject({ status: 401 });
    expect(useAuthStore.getState().isAuthenticated).toBe(false);
  });
});
