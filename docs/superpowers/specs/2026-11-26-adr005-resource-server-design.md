# ADR-005 compliance: Phantom Token with JWT downstream, resource server in every service

Date: 2026-11-26. Closes finding F-44 / open question OQ-11 (vault note 28). Sources: ADR-005, ADR-022 (note 28), gateway spec note 31 §2, RBAC note 03 §5, glossary note 27 §6.

## Target (from the specs)

1. The SPA only ever holds opaque tokens `opq_acc_*` / `opq_ref_*` (unchanged).
2. users obtains Keycloak tokens (code exchange; password grant only where allowed) and stores the **Keycloak access JWT** in the Redis session `opaque:access:<token>`; refresh rotates both opaque tokens and refreshes the Keycloak tokens with the stored Keycloak refresh token.
3. The gateway resolves the opaque token in Redis, strips every client identity header (`X-User-*`, `X-Tenant-Id`, `X-Company-Capabilities`, `X-Internal-Auth`, `X-Environment`, `X-Acting-Company-Id`, `X-Auth-Token-Type`) and forwards `Authorization: Bearer <access JWT>` + `X-Correlation-Id`. No HMAC.
4. Every service is an `oauth2-resource-server`: signature via Keycloak JWKS (internal URL), `iss` must equal the public issuer, `exp` checked. Identity comes only from claims. Header-based authentication (`GatewayHeadersAuthenticationFilter`, `InternalAuthSigner`, "insecure" mode) is removed from main code.
5. Authorization unchanged: `@PreAuthorize` roles + `TenantGuard` (foreign → 404), tenant only from claim `company_id`.

## Claims contract (Keycloak → services)

| claim | source in Keycloak | mapped to |
|---|---|---|
| `user_id` | user attribute `nexlify_user_id` (users DB id) | `CurrentUser.userId` |
| `company_id` | user attribute `company_id` | `CurrentUser.companyId` (tenant) |
| `capabilities` | multivalued user attribute `company_capabilities` | `CurrentUser.capabilities` |
| `realm_access.roles` | realm roles (note 27 §6) | `ROLE_<role>` authorities |
| `email` | email | `CurrentUser.email` |

Protocol mappers are defined on the `application-client` (and the internal client below). Keycloak 26 declarative user profile drops unknown attributes, so the realm must declare these attributes (or set the unmanaged attribute policy) — `Configuration/keycloak/realm-export.json`.

## users is the source of truth; Keycloak is synced

users writes `nexlify_user_id`, `company_id`, `company_capabilities` and realm roles to Keycloak through the admin REST API whenever a user is created/invited/activated, roles change, or company capabilities change (registration, verification, blocking). Seeded demo users in `realm-export.json` carry the same attributes as the users seed (`backend/README.md`, canonical identity table). A sync failure must not silently leave Keycloak stale: retry via the outbox/event the change already emits, and log loudly.

## Login paths

- SSO: Authorization Code + PKCE (already in place) → `exchange-code`.
- Password `POST /auth/login`: users calls the Keycloak token endpoint with `grant_type=password` (direct access grants). Allowed only when `nexlify.auth.password-login.enabled=true` — profiles `test` and `local` (developer convenience, demo role bar in dev builds). Off by default and in the `k8s` profile (defence stand), as ADR-022 requires; then `/auth/login` answers 404 `AUTH_PASSWORD_LOGIN_DISABLED`. Lead's call: extending ADR-022's "test only" to `local` is recorded in note 28.
- Token lifetimes per note 31: access JWT 5 min, opaque access TTL ≤ JWT lifetime, refresh 30 min.

## Service-to-service calls

`InternalRestClients` stops signing headers. Rules:
- Inside an HTTP request: propagate the caller's bearer JWT (user context preserved).
- Outside a request (Kafka consumers, schedulers, saga timeouts) or where code explicitly asks for system identity: a client-credentials token of the confidential client `nexlify-internal` (service account with realm role `SYSTEM_INTERNAL`; hardcoded claims `user_id = 00000000-0000-0000-0000-00000000000b`, `company_id = 00000000-0000-0000-0000-000000000001`). Token cached until shortly before expiry.
- `X-Acting-Company-Id` stays honoured only for `SYSTEM_INTERNAL` principals (now proven by a verified JWT); the gateway strips it from client requests.

## WebSocket (notification)

STOMP `CONNECT` keeps carrying the opaque token (the SPA has no JWT). notification resolves it in Redis to the session's access JWT and authenticates the principal by decoding that JWT with the same `JwtDecoder` — never from session fields directly.

## Configuration

Commons properties (env-driven, no secrets in yml):
- `nexlify.security.jwt.jwk-set-uri` (default `http://localhost:9090/realms/nexlify/protocol/openid-connect/certs`; k8s: `http://keycloak:8080/...`)
- `nexlify.security.jwt.issuer` (default `http://localhost:9090/realms/nexlify`; k8s: `http://auth.nexlify.localhost/realms/nexlify`). In k8s Keycloak must be started with `KC_HOSTNAME` so the issued `iss` equals the public issuer.
- `nexlify.internal.client-id` / `nexlify.internal.client-secret` (`NEXLIFY_INTERNAL_CLIENT_SECRET`) for client credentials.
- `NEXLIFY_INTERNAL_SECRET` (HMAC) is removed from services, gateway, compose, dev-up.sh and k8s.

## Tests

`platform-commons` publishes Gradle **test fixtures** (`java-test-fixtures`): a fixed test RSA key, `TestJwts.bearer(userId, companyId, roles, capabilities)` / `TestJwts.system()`, and a test auto-configuration that provides a `JwtDecoder` for that key (active only when the fixtures are on the test classpath and no JWKS URI is configured). Services replace identity headers in tests with `Authorization: Bearer <TestJwts…>`. Required security tests per ADR-005 consequences: no token → 401, forged/expired/wrong-issuer token → 401, role mismatch → 403, foreign tenant → 404, client-sent `X-User-*` headers are ignored.

## Out of scope

Authorization rules themselves (roles × operations matrix) are unchanged; only where identity comes from.
