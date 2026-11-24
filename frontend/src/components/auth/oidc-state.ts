/**
 * OIDC `state` for the Keycloak authorize redirect (CSRF / login-CSRF protection, UI-03).
 * The login start stores a fresh random value; SCR-004 accepts the callback only when the returned
 * `state` equals the stored one (fail closed) and always removes it afterwards.
 */
export const OAUTH_STATE_KEY = 'oauth_state';

function randomState(): string {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

/** Adds a new random `state` to the authorize URL and remembers it for the callback. */
export function withOAuthState(authorizeUrl: string): string {
  const state = randomState();
  window.sessionStorage.setItem(OAUTH_STATE_KEY, state);
  const url = new URL(authorizeUrl);
  url.searchParams.set('state', state);
  return url.toString();
}

/** Reads and removes the stored state; true only when both exist and match. */
export function consumeOAuthState(returned: string | null): boolean {
  const expected = window.sessionStorage.getItem(OAUTH_STATE_KEY);
  window.sessionStorage.removeItem(OAUTH_STATE_KEY);
  return Boolean(expected && returned && returned === expected);
}
