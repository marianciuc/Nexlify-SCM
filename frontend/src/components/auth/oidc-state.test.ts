import { beforeEach, describe, expect, it } from 'vitest';

import {
  OAUTH_STATE_KEY,
  OIDC_NONCE_KEY,
  consumeNonce,
  createNonce,
  withNonce,
  PKCE_VERIFIER_KEY,
  consumeOAuthState,
  consumePkceVerifier,
  createPkcePair,
  withOAuthState,
  withPkce,
} from './oidc-state';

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

  it('PKCE: 43-char base64url verifier and S256 challenge (RFC 7636 appendix B vector)', async () => {
    const { verifier, challenge } = await createPkcePair();
    expect(verifier).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(challenge).toMatch(/^[A-Za-z0-9_-]{43}$/);
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode('dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk'));
    const b64 = btoa(String.fromCharCode(...new Uint8Array(digest))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    expect(b64).toBe('E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM');
  });

  it('PKCE: adds code_challenge (S256) and keeps the verifier for exactly one callback', async () => {
    const url = new URL(await withPkce('http://kc/auth?client_id=c'));
    expect(url.searchParams.get('code_challenge_method')).toBe('S256');
    const verifier = window.sessionStorage.getItem(PKCE_VERIFIER_KEY);
    expect(verifier).toMatch(/^[A-Za-z0-9_-]{43}$/);
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier!));
    const expected = btoa(String.fromCharCode(...new Uint8Array(digest))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    expect(url.searchParams.get('code_challenge')).toBe(expected);
    expect(consumePkceVerifier()).toBe(verifier);
    expect(consumePkceVerifier()).toBeNull();
  });

  it('nonce: 43-char base64url, fresh per login attempt', () => {
    const a = createNonce();
    expect(a).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(createNonce()).not.toBe(a);
  });

  it('nonce: added to the authorize URL next to state and kept for exactly one code exchange', () => {
    const url = new URL(withNonce(withOAuthState('http://kc/auth?client_id=c')));
    const nonce = url.searchParams.get('nonce');
    expect(nonce).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(url.searchParams.get('state')).toBe(window.sessionStorage.getItem(OAUTH_STATE_KEY));
    expect(window.sessionStorage.getItem(OIDC_NONCE_KEY)).toBe(nonce);
    expect(consumeNonce()).toBe(nonce);
    expect(consumeNonce()).toBeNull();
  });
});
