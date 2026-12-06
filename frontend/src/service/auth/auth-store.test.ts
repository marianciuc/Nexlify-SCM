import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';

import {OIDC_NONCE_KEY} from '@/components/auth/oidc-state';
import {SecurityScope} from '@/types/api';

import useAuthStore, {SESSION_FIXTURE_USER_KEY, SESSION_REFRESH_TOKEN_KEY} from './auth-store';

function jsonResponse(status: number, body: unknown) {
    return new Response(JSON.stringify(body), {status, headers: {'Content-Type': 'application/json'}});
}

const pair = (n: number) => ({
    access_token: `opq_acc_${n}`,
    refresh_token: `opq_ref_${n}`,
    expires_in: 900,
    token_type: 'Bearer',
    user: {id: 'usr-12', email: 'purchaser@baltyk.pl', firstName: 'Anna', lastName: 'Zakup', companyId: 'cmp-10', roles: ['PURCHASER']},
});

/** Only the token keys matter: other features may keep non-secret preferences in localStorage. */
function localStorageTokens(): string[] {
    return Object.keys(localStorage).filter((key) => /token|user_data/i.test(key));
}

describe('auth-store (F-22: tokens never in localStorage)', () => {
    const originalFetch = global.fetch;

    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
        useAuthStore.getState().clearAuth();
    });

    afterEach(() => {
        global.fetch = originalFetch;
        vi.restoreAllMocks();
        useAuthStore.getState().clearAuth();
    });

    it('starts unauthenticated', () => {
        const state = useAuthStore.getState();
        expect(state.isAuthenticated).toBe(false);
        expect(state.accessToken).toBeNull();
        expect(state.userData).toBeNull();
        expect(state.userScope).toEqual([]);
    });

    it('does not invent claims for an opaque token', () => {
        expect(useAuthStore.getState().parseToken('opq_acc_sample')).toBeNull();
    });

    it('keeps the access token in memory and the refresh token in sessionStorage only', () => {
        useAuthStore.getState().updateAuth(pair(1));

        const state = useAuthStore.getState();
        expect(state.isAuthenticated).toBe(true);
        expect(state.accessToken).toBe('opq_acc_1');
        expect(state.userData?.email).toBe('purchaser@baltyk.pl');
        expect(state.accessTokenExpirationDate!.getTime()).toBeGreaterThan(Date.now() + 800_000);
        expect(sessionStorage.getItem(SESSION_REFRESH_TOKEN_KEY)).toBe('opq_ref_1');
        expect(JSON.stringify(sessionStorage)).not.toContain('opq_acc_1');
        expect(localStorageTokens()).toEqual([]);
    });

    it('logout clears memory and sessionStorage and revokes the session with the old token', async () => {
        const fetchMock = vi.fn().mockResolvedValue(new Response(null, {status: 204}));
        global.fetch = fetchMock;
        useAuthStore.getState().updateAuth(pair(1));

        useAuthStore.getState().logout();

        const state = useAuthStore.getState();
        expect(state.isAuthenticated).toBe(false);
        expect(state.accessToken).toBeNull();
        expect(state.userData).toBeNull();
        expect(sessionStorage.getItem(SESSION_REFRESH_TOKEN_KEY)).toBeNull();
        await vi.waitFor(() => expect(fetchMock).toHaveBeenCalled());
        const [url, init] = fetchMock.mock.calls[0]!;
        expect(String(url)).toContain('/api/v1/auth/logout');
        expect(init.headers.Authorization).toBe('Bearer opq_acc_1');
    });

    it('init() restores the session after a reload by rotating the stored refresh token', async () => {
        sessionStorage.setItem(SESSION_REFRESH_TOKEN_KEY, 'opq_ref_1');
        const fetchMock = vi.fn().mockResolvedValue(jsonResponse(200, pair(2)));
        global.fetch = fetchMock;

        await useAuthStore.getState().init();

        const [url, init] = fetchMock.mock.calls[0]!;
        expect(String(url)).toContain('/api/v1/auth/refresh');
        expect(JSON.parse(init.body)).toEqual({refresh_token: 'opq_ref_1'});
        expect(init.headers.Authorization).toBeUndefined();
        const state = useAuthStore.getState();
        expect(state.isAuthenticated).toBe(true);
        expect(state.accessToken).toBe('opq_acc_2');
        expect(state.userData?.roles).toEqual(['PURCHASER']);
        expect(sessionStorage.getItem(SESSION_REFRESH_TOKEN_KEY)).toBe('opq_ref_2');
    });

    it('init() removes tokens left in localStorage by older builds and does not trust them', async () => {
        localStorage.setItem('access_token', 'opq_demo_token_buyer');
        localStorage.setItem('refresh_token', 'opq_ref_old');
        localStorage.setItem('user_data', '{"id":"usr-buyer"}');

        await useAuthStore.getState().init();

        expect(useAuthStore.getState().isAuthenticated).toBe(false);
        expect(localStorageTokens()).toEqual([]);
    });

    it('a rejected refresh ends the session; concurrent callers share one request (rotation-safe)', async () => {
        sessionStorage.setItem(SESSION_REFRESH_TOKEN_KEY, 'opq_ref_1');
        const fetchMock = vi.fn().mockResolvedValue(jsonResponse(401, {code: 'AUTH_REFRESH_INVALID'}));
        global.fetch = fetchMock;

        const [a, b] = await Promise.all([useAuthStore.getState().refreshToken(), useAuthStore.getState().refreshToken()]);

        expect(a).toBe(false);
        expect(b).toBe(false);
        expect(fetchMock).toHaveBeenCalledTimes(1);
        expect(sessionStorage.getItem(SESSION_REFRESH_TOKEN_KEY)).toBeNull();
        expect(useAuthStore.getState().isTokenRefreshing).toBeNull();
    });

    it('a network failure during refresh keeps the refresh token for a later retry', async () => {
        sessionStorage.setItem(SESSION_REFRESH_TOKEN_KEY, 'opq_ref_1');
        global.fetch = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'));

        expect(await useAuthStore.getState().refreshToken()).toBe(false);
        expect(sessionStorage.getItem(SESSION_REFRESH_TOKEN_KEY)).toBe('opq_ref_1');
    });

    it('a quiet refresh (after a plan change) keeps the session when the server answers 503', async () => {
        useAuthStore.getState().updateAuth(pair(1));
        global.fetch = vi.fn().mockResolvedValue(jsonResponse(503, {code: 'AUTH_IDENTITY_SYNC_FAILED'}));

        expect(await useAuthStore.getState().refreshToken({quiet: true})).toBe(false);

        expect(useAuthStore.getState().isAuthenticated).toBe(true);
        expect(useAuthStore.getState().accessToken).toBe('opq_acc_1');
        expect(sessionStorage.getItem(SESSION_REFRESH_TOKEN_KEY)).toBe('opq_ref_1');
        expect(useAuthStore.getState().isTokenRefreshing).toBeNull();
    });

    it('a quiet refresh still ends the session when the refresh token is rejected (401)', async () => {
        useAuthStore.getState().updateAuth(pair(1));
        global.fetch = vi.fn().mockResolvedValue(jsonResponse(401, {code: 'AUTH_REFRESH_INVALID'}));

        expect(await useAuthStore.getState().refreshToken({quiet: true})).toBe(false);

        expect(useAuthStore.getState().isAuthenticated).toBe(false);
        expect(sessionStorage.getItem(SESSION_REFRESH_TOKEN_KEY)).toBeNull();
    });

    it('login() fails without a fabricated session when the gateway rejects the credentials', async () => {
        global.fetch = vi.fn().mockResolvedValue(jsonResponse(401, {code: 'INVALID_CREDENTIALS'}));

        await expect(useAuthStore.getState().login({email: 'admin@x.pl', password: 'admin'})).rejects.toMatchObject({status: 401});
        expect(useAuthStore.getState().isAuthenticated).toBe(false);
        expect(useAuthStore.getState().accessToken).toBeNull();
    });

    it('loginWithCode() sends the PKCE verifier only when one is given', async () => {
        const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(jsonResponse(200, pair(3))));
        global.fetch = fetchMock;

        await useAuthStore.getState().loginWithCode('c1', 'http://localhost:3000/auth/callback', 'v'.repeat(43));
        await useAuthStore.getState().loginWithCode('c2', 'http://localhost:3000/auth/callback');

        expect(JSON.parse(fetchMock.mock.calls[0]![1].body)).toEqual({
            code: 'c1', redirectUri: 'http://localhost:3000/auth/callback', codeVerifier: 'v'.repeat(43),
        });
        expect(JSON.parse(fetchMock.mock.calls[1]![1].body)).toEqual({code: 'c2', redirectUri: 'http://localhost:3000/auth/callback'});
    });

    it('loginWithCode() forwards the OIDC nonce for the server-side ID token check', async () => {
        const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(jsonResponse(200, pair(3))));
        global.fetch = fetchMock;

        await useAuthStore.getState().loginWithCode('c1', 'http://localhost:3000/auth/callback', 'v'.repeat(43), 'n'.repeat(43));

        expect(JSON.parse(fetchMock.mock.calls[0]![1].body)).toEqual({
            code: 'c1', redirectUri: 'http://localhost:3000/auth/callback', codeVerifier: 'v'.repeat(43), nonce: 'n'.repeat(43),
        });
    });

    it('the Keycloak authorize URL carries a nonce that is stored for the callback', async () => {
        const url = new URL(await useAuthStore.getState().getKeycloakLoginUrl());
        const nonce = url.searchParams.get('nonce');
        expect(nonce).toMatch(/^[A-Za-z0-9_-]{43}$/);
        expect(sessionStorage.getItem(OIDC_NONCE_KEY)).toBe(nonce);
        expect(url.searchParams.get('code_challenge_method')).toBe('S256');
    });

    it('after an explicit logout the next SSO sign-in forces credentials (prompt=login) until a login succeeds', async () => {
        global.fetch = vi.fn().mockResolvedValue(new Response(null, {status: 204}));
        expect(new URL(await useAuthStore.getState().getKeycloakLoginUrl()).searchParams.get('prompt')).toBeNull();

        useAuthStore.getState().updateAuth(pair(1));
        useAuthStore.getState().logout();
        const url = new URL(await useAuthStore.getState().getKeycloakLoginUrl());
        expect(url.searchParams.get('prompt')).toBe('login');
        expect(url.searchParams.get('state')).toMatch(/^[0-9a-f]{64}$/);

        useAuthStore.getState().updateAuth(pair(2));
        expect(new URL(await useAuthStore.getState().getKeycloakLoginUrl()).searchParams.get('prompt')).toBeNull();
    });

    it('fixture sessions are refused outside fixture mode', () => {
        expect(() => useAuthStore.getState().startFixtureSession({id: 'usr-x', email: '', firstName: '', lastName: ''})).toThrow();
        expect(sessionStorage.getItem(SESSION_FIXTURE_USER_KEY)).toBeNull();
    });

    it('checks permissions using hasPermissions', () => {
        useAuthStore.setState({userScope: [SecurityScope.MOD_001_001, SecurityScope.MOD_001_002]});
        expect(useAuthStore.getState().hasPermissions([SecurityScope.MOD_001_001])).toBe(true);
        expect(useAuthStore.getState().hasPermissions([])).toBe(true);
    });
});
