import { describe, it, expect, beforeEach } from 'vitest';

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
  beforeEach(() => {
    localStorage.clear();
    useAuthStore.getState().logout();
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

  it('switching persona updates the signed-in user and tenant', () => {
    const buyer = DEMO_ROLES[0]!;
    applyDemoPersona(buyer);

    expect(useEnvironmentStore.getState().currentTenant.name).toBe('Hurtownia Bracia Nowak Sp. j.');
    const user = useAuthStore.getState().userData;
    expect(user?.roles).toEqual(['PURCHASER']);
    expect(user?.companyCapabilities).toEqual(['BUY']);
    expect(useAuthStore.getState().isAuthenticated).toBe(true);
  });
});
