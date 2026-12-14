# WS-9: реестры — план реализации

> Дизайн: `docs/superpowers/specs/2026-12-14-ws9-registries-design.md`. Ветка `feat/ws9-registries` от `dev@81b94ac1`.

**Цель.** Белый список VAT на новом адресе Минфина; курсы NBP (таблица A) живым запросом с кэшем и правилом VAT; живые реестры без
договора (белый список, VIES, KRS, GUS BIR1 test, NBP) подтверждены вызовом и покрыты контрактными тестами на WireMock; CEIDG и бюро
долгов остаются заглушками.

**Архитектура.** `integration.fx`: порт `FxRateSource` с адаптерами MOCK/LIVE, кэш `fx_rates` (V9), `FxRateService`, read-эндпоинты
`/api/v1/integration/fx-rates/**`. Белый список: только URL по умолчанию и нормализация хвоста `/api`.

**Ограничения.** Новых зависимостей между слайсами ArchUnit нет (хранилища не меняются); один HTTP-статус на код; JaCoCo >= 75 %; в
`check` нет настоящей сети; тяжёлое только через `scripts/remote.sh`.

## Задачи

- [x] 1. Проверка с хоста сборки: новый и тестовый адреса белого списка, старый, WL2, VIES, NBP (200 и 404 на выходной).
- [x] 2. Белый список: `DEFAULT_VAT_WHITELIST_URL`, `application.yaml`, `NEXLIFY_REGISTRIES_VAT_WHITELIST_URL`, срез `/api`.
- [x] 3. NBP: `FxProperties`, `FxRate`, `FxRateSource`, `NbpFxRateSource` (HTTPS), `MockFxRateSource` + `PolishHolidays`.
- [x] 4. Кэш: миграция V9 `fx_rates`, `FxRateEn`, `FxRateRepository`, `JpaFxRateCache` (день без таблицы кэшируется после его конца).
- [x] 5. `FxRateService` (обход выходных, правило VAT ст. 31a, округление), `FxRateController`, `FxConfig`; ворота JaCoCo для `fx*`.
- [x] 6. Тесты: WireMock для белого списка/KRS/VIES/BIR1/NBP, логика, веб, миграция (IT), `liveTest` для NBP.
- [x] 7. Коды ошибок (`error-codes.md`) и заморозка OpenAPI `integration.json`.
- [x] 8. E2E `real-backend-e19-fx-rates.spec.ts`.
- [x] 9. Проверка на хосте: `check integration`, `liveTest`, контракты, E2E (e19 + золотой путь + реестро-зависимые).
- [x] 10. Заметки vault 26 и 61.
