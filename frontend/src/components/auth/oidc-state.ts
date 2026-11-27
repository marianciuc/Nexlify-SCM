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

/**
 * PKCE (RFC 7636, S256) for the public `application-client` (note 14 §3). The verifier lives in sessionStorage
 * only between the redirect and the callback and is removed when the callback reads it.
 */
export const PKCE_VERIFIER_KEY = 'oauth_pkce_verifier';

/**
 * PKCE is on by default: the users service forwards `codeVerifier` to Keycloak and the realm client requires
 * S256. `VITE_SSO_PKCE=false` switches it off only for a Keycloak without that requirement.
 */
export function pkceEnabled(): boolean {
  return import.meta.env.VITE_SSO_PKCE !== 'false';
}

function base64Url(bytes: Uint8Array): string {
  let binary = '';
  bytes.forEach((b) => (binary += String.fromCharCode(b)));
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

/** 32 random bytes → 43-char base64url verifier; challenge = BASE64URL(SHA-256(verifier)). */
export async function createPkcePair(): Promise<{ verifier: string; challenge: string }> {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  const verifier = base64Url(bytes);
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
  return { verifier, challenge: base64Url(new Uint8Array(digest)) };
}

/** Adds `code_challenge` (S256) to the authorize URL and remembers the verifier for the callback. */
export async function withPkce(authorizeUrl: string): Promise<string> {
  const { verifier, challenge } = await createPkcePair();
  window.sessionStorage.setItem(PKCE_VERIFIER_KEY, verifier);
  const url = new URL(authorizeUrl);
  url.searchParams.set('code_challenge', challenge);
  url.searchParams.set('code_challenge_method', 'S256');
  return url.toString();
}

/** Reads and removes the stored verifier (one use per login attempt). */
export function consumePkceVerifier(): string | null {
  const verifier = window.sessionStorage.getItem(PKCE_VERIFIER_KEY);
  window.sessionStorage.removeItem(PKCE_VERIFIER_KEY);
  return verifier;
}

/**
 * OIDC `nonce` (OIDC Core 3.1.2.1, note 14 §3): binds the ID token to this login attempt (code injection / replay).
 * The SPA never receives the ID token — users exchanges the code (BFF, ADR-022) — so the stored value is sent with
 * `POST /auth/exchange-code` and users compares it with the ID token's `nonce` claim (mismatch → 401
 * `AUTH_NONCE_MISMATCH`). Same lifetime as `state`: written at the redirect, read and removed once on the callback.
 */
export const OIDC_NONCE_KEY = 'oauth_nonce';

/** 32 random bytes → 43-char base64url nonce. */
export function createNonce(): string {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  return base64Url(bytes);
}

/** Adds a fresh `nonce` to the authorize URL and remembers it for the code exchange. */
export function withNonce(authorizeUrl: string): string {
  const nonce = createNonce();
  window.sessionStorage.setItem(OIDC_NONCE_KEY, nonce);
  const url = new URL(authorizeUrl);
  url.searchParams.set('nonce', nonce);
  return url.toString();
}

/** Reads and removes the stored nonce (one use per login attempt). */
export function consumeNonce(): string | null {
  const nonce = window.sessionStorage.getItem(OIDC_NONCE_KEY);
  window.sessionStorage.removeItem(OIDC_NONCE_KEY);
  return nonce;
}
