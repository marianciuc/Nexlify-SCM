/**
 * Session state for the SPA (frontend note 14 §3, finding F-22 / BL-17).
 *
 * Token storage:
 * - the opaque access token (`opq_acc_…`) lives in memory only (this store), never in Web Storage;
 * - the opaque refresh token (`opq_ref_…`) lives in sessionStorage: it survives F5 in the same tab but not closing
 *   the tab, and is never in localStorage. The gateway has no HttpOnly-cookie refresh flow, so this is the safest
 *   option that still restores the session on reload;
 * - the user profile is not persisted: on reload `init()` rotates the refresh token and takes the user from the
 *   refresh response.
 *
 * Refresh tokens rotate server-side (GETDEL in the users service), so every refresh goes through one in-flight
 * promise per tab, and the access token is refreshed shortly before it expires.
 */
import {decodeJwt} from 'jose';
import {create} from 'zustand';

import {fixturesEnabled} from '@/api/fixtures-mode';
import {pkceEnabled, withNonce, withOAuthState, withPkce} from '@/components/auth/oidc-state';
import {SecurityScope, type SchemaCredentialsRequest, type SchemaTokenPair} from '@/types/api';

interface JWTPayload {
    sub: string;
    email: string;
    given_name: string;
    family_name: string;
    realm_access?: { roles: string[] };
    exp: number;
    iat: number;
    iss?: string;
}

export interface User {
    id: string;
    email: string;
    firstName: string;
    lastName: string;
    companyName?: string;
    companyId?: string;
    /** Canonical roles (03 §5.1), e.g. PURCHASER, SALES_MANAGER. Never defaulted on the client. */
    roles?: string[];
    /** Company capabilities BUY / SELL / PLATFORM / CARRY from /auth/me. */
    companyCapabilities?: string[];
    securityScopes?: string[];
}

interface AuthState {
    userData: User | null;
    isAuthenticated: boolean;
    isLoading: boolean;
    accessToken: string | null;
    accessTokenExpirationDate: Date | null;
    userScope: SecurityScope[];
    isTokenRefreshing: Promise<boolean> | null;

    login: (credentials: SchemaCredentialsRequest) => Promise<void>;
    loginWithCode: (code: string, redirectUri: string, codeVerifier?: string | null, nonce?: string | null) => Promise<void>;
    getKeycloakLoginUrl: () => Promise<string>;
    logout: () => void;
    /**
     * Rotates the token pair. {@code quiet}: best-effort refresh (e.g. to pick up new claims after a plan change) —
     * a server error (5xx, e.g. the identity sync still running) keeps the current session; the regular scheduled
     * refresh retries later. A rejected refresh token (4xx) still ends the session.
     */
    refreshToken: (options?: { quiet?: boolean }) => Promise<boolean>;
    hasPermissions: (scopes: SecurityScope[]) => boolean;
    addAuthHeader: (request: Request) => Promise<Request>;
    clearAuth: () => void;
    updateAuth: (response: SchemaTokenPair & { user?: any }) => void;
    parseToken: (token: string) => JWTPayload | null;
    /** Fixture mode only (offline demo, tests): a signed-in user without any token. */
    startFixtureSession: (user: User) => void;
    init: () => Promise<void>;
}

/** sessionStorage key of the opaque refresh token (per tab, cleared when the tab closes). */
export const SESSION_REFRESH_TOKEN_KEY = 'nexlify_refresh_token';
/** sessionStorage key of the fixture-mode demo user (no token; only read while fixtures are on). */
export const SESSION_FIXTURE_USER_KEY = 'nexlify_fixture_user';
/**
 * Set by an explicit logout: the next Keycloak sign-in uses `prompt=login`, so a still-active Keycloak SSO session
 * cannot sign the user straight back in without credentials (the users service does not end the Keycloak session).
 */
export const SESSION_FORCE_LOGIN_KEY = 'nexlify_force_login';
/** Keys written by older builds to localStorage; removed on start so no token stays behind. */
const LEGACY_LOCAL_KEYS = ['access_token', 'refresh_token', 'user_data'];
/** Refresh this long before the access token expires (note 14 §3: "за 30 с до истечения"). */
const REFRESH_AHEAD_MS = 30_000;

const DEFAULT_SCOPES = [
    SecurityScope.MOD_001_001,
    SecurityScope.MOD_001_002,
];

function session(): Storage | null {
    try {
        return typeof window !== 'undefined' ? window.sessionStorage : null;
    } catch {
        return null;
    }
}

function readSession(key: string): string | null {
    try {
        return session()?.getItem(key) ?? null;
    } catch {
        return null;
    }
}

function writeSession(key: string, value: string | null): void {
    try {
        if (value === null) session()?.removeItem(key);
        else session()?.setItem(key, value);
    } catch {
        // Storage unavailable (private mode / quota): the in-memory session still works until reload.
    }
}

function removeLegacyTokens(): void {
    try {
        if (typeof window === 'undefined') return;
        LEGACY_LOCAL_KEYS.forEach((key) => window.localStorage.removeItem(key));
    } catch {
        // Storage unavailable: nothing to clean.
    }
}

let refreshTimer: ReturnType<typeof setTimeout> | undefined;

function cancelScheduledRefresh(): void {
    if (refreshTimer !== undefined) clearTimeout(refreshTimer);
    refreshTimer = undefined;
}

/** Status of an auth endpoint failure (0 = network / gateway unreachable). */
function failureStatus(error: unknown): number {
    const status = (error as { status?: unknown } | null)?.status;
    return typeof status === 'number' ? status : 0;
}

const useAuthStore = create<AuthState>((set, get) => {
    const scheduleRefresh = (expiresAt: Date | null) => {
        cancelScheduledRefresh();
        if (!expiresAt || typeof window === 'undefined') return;
        const delay = Math.max(expiresAt.getTime() - Date.now() - REFRESH_AHEAD_MS, 5_000);
        refreshTimer = setTimeout(() => {
            refreshTimer = undefined;
            void get().refreshToken();
        }, delay);
    };

    return {
        userData: null,
        isAuthenticated: false,
        isLoading: false,
        accessToken: null,
        accessTokenExpirationDate: null,
        userScope: [],
        isTokenRefreshing: null,

        parseToken: (token: string): JWTPayload | null => {
            // Standard JWT (3 dot-separated parts): claims carry expiry and roles.
            if (token && token.split('.').length === 3) {
                try {
                    const payload = decodeJwt(token) as JWTPayload;
                    const roles = payload.realm_access?.roles || [];
                    const scopes = roles.filter((scope): scope is SecurityScope =>
                        Object.values(SecurityScope).includes(scope as SecurityScope)
                    );
                    set({
                        accessTokenExpirationDate: new Date(payload.exp * 1000),
                        userScope: scopes.length > 0 ? scopes : DEFAULT_SCOPES,
                    });
                    return payload;
                } catch {
                    // Not a JWT after all: treat as opaque.
                }
            }
            // Opaque token (Phantom Token pattern): no claims on the client; identity comes from the server's `user`.
            return null;
        },

        clearAuth: () => {
            cancelScheduledRefresh();
            writeSession(SESSION_REFRESH_TOKEN_KEY, null);
            writeSession(SESSION_FIXTURE_USER_KEY, null);
            removeLegacyTokens();
            set({
                userData: null,
                isAuthenticated: false,
                accessToken: null,
                accessTokenExpirationDate: null,
                userScope: [],
                isLoading: false,
                isTokenRefreshing: null,
            });
        },

        updateAuth: (response: SchemaTokenPair & { user?: any }) => {
            const payload = get().parseToken(response.access_token);

            let userData: User;
            if (response.user) {
                userData = {
                    id: response.user.id || '',
                    email: response.user.email || '',
                    firstName: response.user.firstName || '',
                    lastName: response.user.lastName || '',
                    companyName: response.user.companyName,
                    companyId: response.user.companyId,
                    roles: response.user.roles || [],
                    companyCapabilities: response.user.companyCapabilities ?? response.user.companyCaps,
                    securityScopes: response.user.securityScopes || ['MOD_001_001', 'MOD_001_002'],
                };
            } else if (payload) {
                userData = {
                    id: payload.sub,
                    email: payload.email,
                    firstName: payload.given_name || '',
                    lastName: payload.family_name || '',
                    roles: payload.realm_access?.roles || [],
                    securityScopes: DEFAULT_SCOPES,
                };
            } else {
                // No user data and no parsable token: an account without roles (guards send it to "/").
                userData = {id: 'usr-unknown', email: '', firstName: '', lastName: '', roles: [], securityScopes: DEFAULT_SCOPES};
            }

            // Opaque tokens carry no exp claim: the server's expires_in (seconds) is authoritative.
            const expiresIn = Number(response.expires_in);
            const isJwt = response.access_token.split('.').length === 3;
            const expiresAt = !isJwt && Number.isFinite(expiresIn) && expiresIn > 0
                ? new Date(Date.now() + expiresIn * 1000)
                : get().accessTokenExpirationDate;

            set({
                userData,
                accessToken: response.access_token,
                accessTokenExpirationDate: expiresAt,
                isAuthenticated: true,
                userScope: DEFAULT_SCOPES,
            });

            // Refresh tokens rotate: always keep the newest one (or drop a stale one when none was issued).
            writeSession(SESSION_REFRESH_TOKEN_KEY, response.refresh_token || null);
            writeSession(SESSION_FORCE_LOGIN_KEY, null);
            scheduleRefresh(expiresAt);
        },

        startFixtureSession: (user: User) => {
            if (!fixturesEnabled()) throw new Error('Fixture sessions are only available in fixture mode');
            cancelScheduledRefresh();
            writeSession(SESSION_REFRESH_TOKEN_KEY, null);
            writeSession(SESSION_FIXTURE_USER_KEY, JSON.stringify(user));
            set({
                userData: user,
                isAuthenticated: true,
                accessToken: null,
                accessTokenExpirationDate: null,
                userScope: DEFAULT_SCOPES,
                isLoading: false,
            });
        },

        login: async (credentials: SchemaCredentialsRequest) => {
            set({isLoading: true});
            try {
                const {http} = await import('@/api/http');
                const response = await http<SchemaTokenPair & { user?: unknown }>('/api/v1/auth/login', {
                    method: 'POST',
                    body: credentials,
                    auth: false,
                });
                get().updateAuth(response);
            } catch (error) {
                // No client-side fallback: a failed login is an error, never a fabricated session.
                get().clearAuth();
                throw error;
            } finally {
                set({isLoading: false});
            }
        },

        getKeycloakLoginUrl: async () => {
            const keycloakBase = (import.meta.env.VITE_KEYCLOAK_URL as string | undefined) ?? 'http://localhost:9090';
            const clientId = (import.meta.env.VITE_KEYCLOAK_CLIENT as string | undefined) ?? 'application-client';
            const realm = 'nexlify';
            const origin = typeof window !== 'undefined' ? window.location.origin : 'http://localhost:3000';
            const url = new URL(`${keycloakBase.replace(/\/$/, '')}/realms/${realm}/protocol/openid-connect/auth`);
            url.searchParams.set('client_id', clientId);
            url.searchParams.set('redirect_uri', `${origin}/auth/callback`);
            url.searchParams.set('response_type', 'code');
            url.searchParams.set('scope', 'openid profile email');
            if (readSession(SESSION_FORCE_LOGIN_KEY)) url.searchParams.set('prompt', 'login');
            if (typeof window === 'undefined') return url.toString();
            // Random OIDC `state` for the fail-closed check on /auth/callback (SCR-004), `nonce` (verified by users
            // against the ID token on exchange-code), plus PKCE S256 when enabled.
            const withState = withNonce(withOAuthState(url.toString()));
            return pkceEnabled() ? withPkce(withState) : withState;
        },

        loginWithCode: async (code: string, redirectUri: string, codeVerifier?: string | null, nonce?: string | null) => {
            set({isLoading: true});
            try {
                const {http} = await import('@/api/http');
                const response = await http<SchemaTokenPair & { user?: unknown }>('/api/v1/auth/exchange-code', {
                    method: 'POST',
                    body: {code, redirectUri, ...(codeVerifier ? {codeVerifier} : {}), ...(nonce ? {nonce} : {})},
                    auth: false,
                });
                get().updateAuth(response);
            } catch (error) {
                get().clearAuth();
                throw error;
            } finally {
                set({isLoading: false});
            }
        },

        logout: () => {
            const token = get().accessToken;
            if (token) {
                // clearAuth() runs before the lazy import resolves, so the token is passed explicitly: the server
                // revokes the session (access + refresh) by the access token.
                import('@/api/http')
                    .then(({http}) => http('/api/v1/auth/logout', {
                        method: 'POST',
                        auth: false,
                        headers: {Authorization: `Bearer ${token}`},
                    }))
                    .catch(() => {});
            }
            get().clearAuth();
            writeSession(SESSION_FORCE_LOGIN_KEY, '1');
        },

        refreshToken: async (options?: { quiet?: boolean }): Promise<boolean> => {
            const inFlight = get().isTokenRefreshing;
            if (inFlight) return inFlight;

            const refreshToken = readSession(SESSION_REFRESH_TOKEN_KEY);
            if (!refreshToken) return false;

            const refreshPromise = (async (): Promise<boolean> => {
                set({isLoading: true});
                try {
                    const {http} = await import('@/api/http');
                    const response = await http<SchemaTokenPair & { user?: unknown }>('/api/v1/auth/refresh', {
                        method: 'POST',
                        body: {refresh_token: refreshToken},
                        auth: false,
                    });
                    get().updateAuth(response);
                    return true;
                } catch (error) {
                    // Rejected (expired, revoked or already rotated): the session is over.
                    // Network failure: keep the refresh token so a later attempt can still restore the session.
                    // Quiet refresh + server error (5xx): the backend kept the session, keep it here too.
                    const status = failureStatus(error);
                    if (status !== 0 && !(options?.quiet && status >= 500)) get().clearAuth();
                    return false;
                } finally {
                    set({isLoading: false, isTokenRefreshing: null});
                }
            })();

            set({isTokenRefreshing: refreshPromise});
            return refreshPromise;
        },

        hasPermissions: (scopes: SecurityScope[]): boolean => {
            const {userScope} = get();
            if (userScope.length === 0) return true;
            return scopes.every(scope => userScope.includes(scope));
        },

        addAuthHeader: async (request: Request): Promise<Request> => {
            const {accessToken} = get();
            if (!accessToken || request.headers.has('Authorization')) return request;
            // Copy the existing headers (spreading a Headers object yields nothing) and add the bearer token.
            const headers = new Headers(request.headers);
            headers.set('Authorization', `Bearer ${accessToken}`);
            return new Request(request, {headers});
        },

        init: async () => {
            removeLegacyTokens();
            if (get().isAuthenticated) return;

            if (fixturesEnabled()) {
                const saved = readSession(SESSION_FIXTURE_USER_KEY);
                if (saved) {
                    try {
                        get().startFixtureSession(JSON.parse(saved) as User);
                        return;
                    } catch {
                        writeSession(SESSION_FIXTURE_USER_KEY, null);
                    }
                }
            }

            // Reload: the access token is gone with the page; rotate the refresh token to get a new pair + user.
            if (readSession(SESSION_REFRESH_TOKEN_KEY)) {
                await get().refreshToken();
            }
        },
    };
});

export default useAuthStore;
