# WS-0b. Вход по API-ключам — дизайн

Дата: 14.12.2026 · Код: `dev@c08d47b5` · Источник требований: `2026-12-05-standalone-wms-master-prompt.md` (раздел 5, абзац WS-0b; раздел 7)
Опирается на: `2026-12-05-ws0-plans-modules-design.md` (функция `API` плана Magazyn Pro), `2026-11-26-adr005-resource-server-design.md` (ADR-005: каждый сервис — resource server, Gateway выдаёт Phantom Token).

Пометки: **[владелец]** — решено владельцем; **[исполнитель]** — моё решение, владелец может его отменить; **[план]** — оставлено плану.

## 1. Зачем

Ключи подключений выдаются в `integration` (`ConnectionService.create`, секрет показывается один раз, хранится SHA-256), но ни один фильтр их не проверяет: Gateway принимает только сессионные токены `opq_acc_…`, а сервисы — только JWT Keycloak. Ключ, который ничего не открывает, не продукт. WS-0b делает ключ рабочим способом входа для компаний с функцией `API` (план Magazyn Pro): ERP или скрипт клиента вызывает API без человека.

## 2. Цели и не цели

Цели: (1) `Authorization: ApiKey <ключ>` или `X-Api-Key: <ключ>` аутентифицирует вызов как роль `INTEGRATION_CLIENT` своей компании; (2) отозванный ключ перестаёт работать сразу, а при потере Redis — не позже чем через 5 минут; (3) компания без функции `API` получает 402 `FEATURE_NOT_IN_PLAN` на каждый вызов по ключу, а не только при выдаче; (4) ключ можно перевыпустить (ротация) с необязательным периодом, когда старый ещё работает; (5) видно «последнее использование»; (6) изоляция тенантов и лимит запросов работают как для людей; (7) маркетплейс и его E2E не меняются.

Не цели: OAuth2 client credentials для клиентов (ключ — не токен доступа клиента), ключи на уровне пользователя, привязка ключа к IP, квоты на объём (кроме лимита запросов), доступ ключа ко всем API (см. §5.4), изменение realm Keycloak.

## 3. Решение

### 3.1. Формат и хранение ключа

Формат не меняется: `nx_live_` + 32 символа из безопасного алфавита (≈ 187 бит энтропии). Хранится только `SHA-256(ключ)` в `connections.key_hash` и маска `nx_live_…xxxx` для интерфейса. Секрет возвращается один раз, в ответе на создание и на ротацию; нигде не логируется (Gateway не пишет заголовки; payload-логирование не затрагивает заголовок Authorization). Так как ключ — случайное значение высокой энтропии, быстрый хэш безопасен (нет словаря для перебора); медленный хэш добавил бы задержку на каждый вызов. Поиск идёт по хэшу целиком, отдельный «префикс для поиска» не нужен: `nx_live_` — только метка вида ключа, которую Gateway проверяет до обращения к Redis (мусор отсекается без IO) **[исполнитель]**.

### 3.2. Как Gateway узнаёт ключ: реестр в Redis

`integration` пишет в Redis запись `apikey:v1:<sha256>` → JSON `{connectionId, companyId, name, scopes, capabilities, rateLimitPerMinute, featureApi}` (без секрета и без хэша внутри). Это тот же приём, что у сессий: `users` пишет `opaque:access:*`, Gateway читает. Gateway не ходит в `integration` на каждый запрос; у Gateway нет доступа к Postgres. Источник истины — Postgres; Redis — выводимое представление **[исполнитель]**.

Жизненный цикл записи: создание/ротация → запись после коммита транзакции (`ApiKeySync.publishAfterCommit`); отзыв, блокировка компании → удаление записи (ключ перестаёт работать на следующем запросе, TTL нет); смена плана (`CompanyEntitlementsChanged`) → запись остаётся, но с `featureApi=false` или `true`; периодическая сверка раз в 5 минут (`reconcile`, ShedLock) переписывает все активные ключи и удаляет записи без живого ключа. Сверка ограничивает устаревание: потерянная запись в Redis, сброс Redis, сбой публикации после коммита лечатся не позже чем за 5 минут. Отзыв через API не ждёт сверки.

### 3.3. Что получают сервисы: JWT, подписанный Gateway (второй доверенный издатель)

Сервисы принимают только JWT. Варианты: (a) сервисный аккаунт Keycloak на компанию с token exchange; (b) один сервисный аккаунт Keycloak с заменой claim — не годится, `company_id` приходит из атрибута пользователя; (c) JWT, подписанный самим Gateway. Выбран **(c)** **[исполнитель]**: не меняет realm Keycloak и не заводит в нём пользователей по числу ключей; claim строятся из записи реестра, а не из запроса клиента, поэтому тенант подделать нельзя.

Gateway подписывает ES256 (EC P-256) JWT на 60 секунд: `iss = nexlify-gateway-api-key`, `sub = user_id = api_key_id = connectionId`, `company_id`, `realm_access.roles = [INTEGRATION_CLIENT]`, `capabilities` (возможности компании на момент создания ключа). Форма claim совпадает с токеном Keycloak, так что `JwtCurrentUserConverter`, `TenantGuard`, `@PreAuthorize` работают без изменений. `platform-commons` получает второго издателя: если задан `nexlify.security.jwt.api-key-public-key`, `IssuerRoutingJwtDecoder` по `iss` выбирает декодер; токен проверяется только публичным ключом Gateway и обязательным `iss`; Keycloak-токен не может быть подписан ключом Gateway и наоборот. Публичный ключ получает только `integration`: ключ достигает только его (§5.4). Закрытый ключ — только у Gateway. Новые переменные: `NEXLIFY_GATEWAY_API_KEY_SIGNING_KEY` (Gateway), `NEXLIFY_SECURITY_JWT_API_KEY_PUBLIC_KEY` (`integration`); без них ключи отвечают 503 `API_KEY_AUTH_DISABLED` и сервис не принимает токены ключей. Dev: пара создаётся `backend/scripts/dev-up.sh` в `backend/.run/`; k8s: `k8s/scripts/prepare.sh` кладёт пару в `.env.secrets`.

### 3.4. Роль и права ключа

Роль одна: `INTEGRATION_CLIENT` (она есть в каноне ролей и в `@PreAuthorize` импортов и экспортов). Область (`scopes`: OFFERS, RECEIPTS, ORDERS, PRICE, LOCATION) по-прежнему проверяет `ImportService.start` для каждого импорта. Добавлено **[исполнитель]**: ключ работает только со своим подключением. Попытка запустить импорт на чужое подключение компании — 403 `API_KEY_CONNECTION_MISMATCH`; список и просмотр заданий ограничены заданиями своего подключения (чужое задание — 404).

### 3.5. План и защита в глубину

1. Gateway: `featureApi=false` → 402 `FEATURE_NOT_IN_PLAN` (код тот же, что при выдаче ключа).
2. `integration`, `ApiKeyCallGuard` (HandlerInterceptor на `/api/v1/imports/**` и `/api/v1/exports/**`): для вызова, где роль `INTEGRATION_CLIENT` без `COMPANY_ADMIN`, проверяет в своей БД, что подключение существует, принадлежит компании токена и активно (иначе 401 `API_KEY_INVALID`), и что по проекции прав у компании есть `API` (иначе 402). Так устаревшая запись Redis или JWT живой минуту после отзыва не дают доступа сверх этой минуты.
3. Выдача и ротация ключа по-прежнему требуют `API`; чтение, отзыв и список — нет (как в WS-0).

### 3.6. Что Gateway принимает и что отдаёт

Порядок фильтров: `ApiKeyAuthGlobalFilter` (HIGHEST_PRECEDENCE+4) → `OpaqueTokenGlobalFilter` (+5) → `RateLimitGlobalFilter` (+10). Ключ ищется в `Authorization: ApiKey …` (без учёта регистра схемы) или, если заголовка Authorization нет, в `X-Api-Key`. `X-Api-Key` рядом с `Authorization: Bearer` игнорируется и удаляется (не гадаем, кто клиент). Ключ и все `X-User-*`, `X-Tenant-Id`, `X-Acting-Company-Id` и т. п. снимаются так же, как для сессий; наружу, к сервису, уходит только `Authorization: Bearer <JWT Gateway>`.

Ответы (формат ProblemDetail Gateway): 401 `API_KEY_INVALID` (нет в реестре, отозван, плохой формат или длиннее 128 символов); 402 `FEATURE_NOT_IN_PLAN`; 403 `API_KEY_SCOPE_DENIED` (путь вне списка §5.4); 429 `RATE_LIMITED`; 503 `AUTH_UNAVAILABLE` (Redis недоступен: закрытая дверь, не открытая) и `API_KEY_AUTH_DISABLED` (нет ключа подписи).

### 3.7. Лимит запросов

Повторно используется `RateLimitGlobalFilter` и тот же Redis-ведёрко: ключ лимита — `user:<connectionId>` (то же поле `SessionData.userId`, которое заполняет фильтр ключа). Новая политика `nexlify-apikey`: 10 запросов в секунду постоянно, всплеск 600 (= 600 запросов в минуту, значение `rate_limit_per_minute`, с которым подключение создаётся); изменяется `GATEWAY_RATE_LIMIT_API_KEY_*`. Изменяющие вызовы импорта (POST/PUT/PATCH `/api/v1/imports/**`) остаются под политикой импортов, как у людей. Индивидуальный лимит на ключ (`rate_limit_per_minute`) пока только хранится и показывается; общий лимит политики одинаков для всех ключей **[исполнитель]**, потому что `RedisRateLimiter` держит конфигурацию по идентификатору политики, а не по ключу.

### 3.8. Аудит и «последнее использование»

Gateway на каждый принятый вызов делает `HSET apikey:lastused <connectionId> <epoch ms>` (без ожидания, ошибка игнорируется). `ApiKeySync.flushLastUsed` раз в 30 секунд (ShedLock) переносит значения в `connections.last_used_at` (только вперёд) и стирает маркеры. Задание импорта по-прежнему пишет `created_by = api-key:<connectionId>`, так что в списке заданий видно, что запустил ключ, а не человек **[исполнитель]**.

### 3.9. Ротация

`POST /api/v1/integrations/connections/{id}/rotate` `{graceMinutes: 0..1440}` (по умолчанию 0): новый секрет (показывается один раз), новая маска, `rotated_at`. При `graceMinutes > 0` старый хэш сохраняется в `previous_key_hash` с `previous_key_expires_at`, а в Redis запись старого ключа получает TTL до этого момента, так что ERP успевает переключиться без простоя; при 0 старый ключ перестаёт работать сразу. Только для активных подключений (отозванное — 409 `CONNECTION_REVOKED`), требует функцию `API` и роль COMPANY_ADMIN. Повторная ротация во время периода льготы заменяет «предыдущий» новым предыдущим. Отзыв отзывает оба ключа.

## 4. Данные и контракты

- Flyway `integration` V8: `connections.previous_key_hash`, `previous_key_expires_at`, `rotated_at`.
- `IntegrationConnection` получает поле `rotatedAt`; новый эндпоинт `rotate` → замороженный OpenAPI обновляется осознанно.
- Новые коды: `API_KEY_INVALID` 401, `API_KEY_SCOPE_DENIED` 403, `API_KEY_CONNECTION_MISMATCH` 403, `API_KEY_AUTH_DISABLED` 503. Существующие: `FEATURE_NOT_IN_PLAN` 402, `CONNECTION_REVOKED` 409, `RATE_LIMITED` 429, `AUTH_UNAVAILABLE` 503. Один код — один статус.
- `integration` получает зависимость от Redis (`REDIS_HOST/PORT/PASSWORD`); в k8s сетевая политика `allow-redis` расширена на `integration`.

## 5. Угрозы и допустимые отказы

1. **Утечка ключа.** Секрет не хранится и не логируется; отзыв мгновенный; JWT живёт ≤ 60 секунд и привязан к одному подключению. Маска `nx_live_…xxxx` не позволяет восстановить ключ.
2. **Подделка тенанта.** Заголовки клиента снимаются; `company_id` берётся из записи реестра по хэшу ключа. Gateway не принимает JWT от клиентов (`eyJ…` отклоняется как раньше).
3. **Повышение привилегий.** Подпись Gateway проверяется только в `integration`; закрытый ключ нигде, кроме Gateway; издатель токена Gateway не принимается как Keycloak и наоборот (тесты `ApiKeyJwtDecoderTest`).
4. **Путь вне области.** Gateway пропускает только `/api/v1/imports/**` (все методы) и `/api/v1/exports/**` (только GET/HEAD); остальное — 403 `API_KEY_SCOPE_DENIED`. Роли сервисов (`COMPANY_ADMIN` у создания экспорта) всё равно проверяются.
5. **Redis недоступен.** Вызовы по ключам — 503 (не открытая дверь); сессии людей работают как раньше только пока Redis жив (так было и до WS-0b).
6. **Старая запись после отзыва при сбое Redis.** Запись вне Redis → ключ не найден → 401. Запись осталась в Redis, а в БД отозвана (сбой публикации) → `ApiKeyCallGuard` отвечает 401, сверка удалит запись не позже чем через 5 минут.

## 5.4. Список путей ключа

Импорты (`/api/v1/imports`, `/api/v1/imports/**`) и экспорты (GET `/api/v1/exports`, `/api/v1/exports/**`). Это всё, что сегодня разрешено роли `INTEGRATION_CLIENT` в `@PreAuthorize`; остальное — для людей. Расширение (заказы, склад через API) — отдельное решение владельца и отдельный поток: тогда публичный ключ получат и остальные сервисы.

## 6. Интерфейс

Экран «Integracje» (`ConnectionScreen`, `IntegrationsScreen`): подтверждает, что секрет показывается один раз (диалог «Skopiuj klucz teraz» с копированием и подсказкой curl `Authorization: ApiKey …`); кнопка «Wygeneruj nowy klucz» (ротация) с выбором льготного периода; колонка «Ostatnie użycie» (уже есть) теперь живая; для компании без функции `API` — понятная панель «Dostęp przez API jest w planie Magazyn Pro» с кнопкой перехода к смене плана, вместо ошибки 402 после нажатия.

## 7. Проверка

Модульные: `ApiKeyJwtDecoderTest` (commons), `ApiKeyAuthIntegrationTest`, `ApiKeyTokenSignerTest` (Gateway), `ApiKeySyncTest`, `ApiKeyCallGuardTest`, `ApiKeyRotationTest`, `ImportServiceApiKeyTest`, `CompanyBlockedApiKeysTest`, `ApiKeyRegistryRedisIT` (Testcontainers Redis). E2E на реальном бэкенде: `real-backend-e18-api-keys.spec.ts`: компания Magazyn Pro выпускает ключ в интерфейсе, вызывает импорт и список по ключу, ротация, отзыв (401), компания Start получает 402.
