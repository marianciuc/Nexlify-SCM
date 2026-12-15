# Backend implementation brief (shared by all service lanes)

Goal: the real backend serves the existing frontend so it works with `VITE_FIXTURES=false`. The frontend is the de-facto API contract; the Obsidian vault specs supply business logic.

## Read first
- `docs/contracts/frontend-api-map.md` — every path the UI calls, grouped by owning service, with TS request/response types. **Match those TS types exactly** (field names, enum string values, nesting, nullability). The fixtures (`frontend/src/api/<domain>/*-fixtures.ts`) show realistic values.
- `backend/README.md` — layout, commands, compose, how `platform-commons` is consumed.
- Vault (read-only): `/Users/vladimirmarianciuc/Documents/Obsidian/DYPLOMA`. Binding code rules: `60-Implementation/60 - 🤖 AGENTS — бриф для кодирующих агентов.md` §5. Events/topics: `20-Architecture/06 - …EDA… Kafka.md`. DDL: `20-Architecture/07 - …DDL.md`. Your service spec lives under `30-Services/<svc>/`; flows in `40-Flows/`; relevant `60-Implementation/WP/WP-*` packages list acceptance criteria.
- Skills to use: `java-springboot`, `springboot-patterns`, `java-junit`, `spring-boot-event-driven-patterns`, `spring-boot-saga-pattern` (orders), `postgresql-table-design`.

## Conventions (decided)
- Identity (ADR-005): the gateway resolves the opaque token and forwards `Authorization: Bearer <Keycloak access JWT>` + `X-Correlation-Id`; every service is an OAuth2 resource server via `platform-commons` (claims `user_id`, `company_id`, `capabilities`, `realm_access.roles` → `CurrentUser` + `ROLE_<role>`). `X-User-*` headers are ignored. Tests use `TestJwts` from the commons test fixtures (see `backend/README.md`). Use `@PreAuthorize` with roles from vault note 03 §5.1, and `TenantGuard` for ownership (foreign data → 404).
- Errors: throw `platform-commons` `DomainException` subclasses with codes `<DOMAIN>_<REASON>` (e.g. `ORDER_INVALID_TRANSITION`). Migrate the service's own `GlobalExceptionHandler`/custom exceptions to commons so every error carries `code` + `correlationId`.
- Pagination: commons page envelope `{content, page, size, totalElements, totalPages}`. Money: commons `Money` → `{"amount":"12.34","currency":"PLN"}` unless the TS type says otherwise (then follow TS).
- Events: only via commons `OutboxWriter` in the same transaction; consumers idempotent via `IdempotentConsumer`, dispatch by envelope `eventType`. Write only to your own `<domain>-events` topic (orders additionally owns `*-commands`). Topic names/event types from note 06.
- DB: your database only (`nexlify_<svc>`, schema `<svc>`, role `svc_<svc>`; ADR-051); Flyway forward-only `V<n>__*.sql`; you may rewrite this service's existing migrations ONLY if they were never meaningful (dev only, no prod data) — prefer adding new ones.
- Server computes prices/totals; never trust client amounts. Time via `Clock` bean. `BigDecimal` for money.
- Seed data: add a dev-only Flyway migration under `db/seed` (enabled via profile `local`) with demo data consistent with the frontend fixtures and the shared demo tenants below, so screens are not empty.

## Shared demo identities (all lanes must use these IDs in seeds)
| company | id | capabilities |
|---|---|---|
| Nexlify Platform | `00000000-0000-0000-0000-000000000001` | PLATFORM, CARRY |
| Hurtownia Bałtyk (buyer) | `00000000-0000-0000-0000-000000000010` | BUY |
| Agro-Pol (seller) | `00000000-0000-0000-0000-000000000020` | SELL |
| Mega-Trade (buyer+seller) | `00000000-0000-0000-0000-000000000030` | BUY, SELL |
Users are seeded by the users lane; other lanes reference company ids only. If fixtures use different ids, the users lane documents the mapping in `backend/README.md`.

## Boundaries (parallel lanes share one working tree)
- Edit ONLY `backend/<your service>/` and the frontend files explicitly granted to you. Do NOT edit `backend/platform-commons` (owner: identity lane) — if you need something there, implement it locally in your service and report it. Do NOT edit `Configuration/`, gateway, other services, or `frontend/src/api/query-keys.ts` unless granted.
- Do NOT commit, push, or run `git stash`/`checkout`/`reset`. Other agents are editing other directories concurrently.
- Ports when booting locally: use the service's own port (users 8081 … integration 8089). Compose infra is already running (postgres, kafka, redis, keycloak, mailpit) — do not stop it.

## Definition of done for a lane
1. Every path in the map for your service is implemented with the exact TS shape (or listed as deliberately deferred with reason).
2. `./gradlew test` green: unit tests for domain logic/FSM + `@WebMvcTest` or Testcontainers integration tests for controllers (shape checks against the TS fields).
3. Service boots against compose with profile `local` and seeded data; smoke `curl` of 3–5 key endpoints through the gateway (opaque token from `/auth/login`) succeeds (report the output briefly).
4. Final report ≤ 300 words: implemented/deferred paths, events produced/consumed, decisions, verification output, open issues for other lanes.
