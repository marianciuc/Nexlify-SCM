# WS-0b: вход по API-ключам — план реализации

> Дизайн: `docs/superpowers/specs/2026-12-14-ws0b-api-keys-design.md`. Ветка `feat/ws0b-api-keys` от `dev`.

**Цель.** Ключ подключения (`nx_live_…`, выдаётся `integration`) становится рабочим способом входа для компаний с функцией `API`
(Magazyn Pro): Gateway принимает `Authorization: ApiKey …` / `X-Api-Key`, выпускает короткоживущий JWT и пускает только на
импорт/экспорт; сервисы проверяют его через второго доверенного издателя.

**Архитектура.** Реестр ключей в Redis (`apikey:v1:<sha256>`), пишет `integration`, читает Gateway; Gateway подписывает ES256-JWT
(60 с); `platform-commons` маршрутизирует декодер по `iss`; вторая проверка плана и привязки к своему подключению в `integration`.

**Ограничения.** Слайсы `integration` не получают новых зависимостей внутри замороженного цикла ArchUnit (новый пакет `apikey`,
setter-инъекция, событие `ApiKeysStale`); хранится только SHA-256; один HTTP-статус на код ошибки; JaCoCo >= 75 %; тяжёлое только через
`scripts/remote.sh`.

## Задачи

- [x] 1. `platform-commons`: константы `INTEGRATION_CLIENT`, `API_KEY_ISSUER`; `IssuerRoutingJwtDecoder`; EC-декодер ES256; тест `ApiKeyJwtDecoderTest`.
- [x] 2. Gateway: пакет `apikey` (`ApiKeyAuthGlobalFilter`, `ApiKeyTokenSigner`, свойства, конфигурация), allowlist импорт/экспорт, `last-used`, политика лимитов `nexlify-apikey`; тесты `ApiKeyAuthIntegrationTest`, `ApiKeyTokenSignerTest`.
- [x] 3. `integration`: миграция V8 (ротация), `apikey` (реестр, событие), `ApiKeySync` (публикация после коммита, сверка раз в 5 мин, сброс last-used), `ApiKeyCallGuard`/`ApiKeyWebConfig`, ротация `POST /connections/{id}/rotate`, привязка импорта к своему подключению; тесты unit + `ApiKeyRegistryRedisIT`.
- [x] 4. Инфраструктура: пара ключей в `dev-up.sh` и `k8s/scripts/prepare.sh`, манифесты (env, NetworkPolicy на Redis для `integration`).
- [x] 5. Frontend: диалог секрета, ограничение по плану, ротация, «последнее использование»; локали pl/en/ru.
- [x] 6. E2E `real-backend-e18-api-keys.spec.ts`.
- [ ] 7. Проверка на сборочном хосте: `remote.sh check platform-commons Gateway integration`, `ci frontend`, `ci k8s`, контракты и коды ошибок, заморозка OpenAPI, E2E e18 + золотой путь.
- [ ] 8. Заметки vault 26 и 61.
