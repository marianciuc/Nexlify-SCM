import { beforeEach, describe, expect, it } from 'vitest';

import { OAUTH_STATE_KEY, consumeOAuthState, withOAuthState } from './oidc-state';

describe('OIDC state (SCR-004, fail closed)', () => {
  beforeEach(() => window.sessionStorage.clear());

  it('adds a random state to the authorize URL and stores it', () => {
    const url = new URL(withOAuthState('http://kc/realms/r/protocol/openid-connect/auth?client_id=c'));
    const state = url.searchParams.get('state');
    expect(state).toMatch(/^[0-9a-f]{64}$/);
    expect(window.sessionStorage.getItem(OAUTH_STATE_KEY)).toBe(state);
    expect(url.searchParams.get('client_id')).toBe('c');
  });

  it('accepts only the matching state and removes it', () => {
    const state = new URL(withOAuthState('http://kc/auth')).searchParams.get('state');
    expect(consumeOAuthState(state)).toBe(true);
    expect(window.sessionStorage.getItem(OAUTH_STATE_KEY)).toBeNull();
    expect(consumeOAuthState(state)).toBe(false);
  });

  it('rejects a missing stored state, a missing returned state and a mismatch', () => {
    expect(consumeOAuthState('abc')).toBe(false);
    withOAuthState('http://kc/auth');
    expect(consumeOAuthState(null)).toBe(false);
    withOAuthState('http://kc/auth');
    expect(consumeOAuthState('other')).toBe(false);
  });
});
