# WS-9. Реестры — дизайн

Дата: 14.12.2026 · Код: `feat/ws9-registries` от `dev@81b94ac1` · Источник требований: `2026-12-05-standalone-wms-master-prompt.md` (раздел 5, WS-9; разделы 6 и 7)
Опирается на: ADR-030 (адаптеры реестров KYB, ACL), заметки vault 24 §5.5 и 37 §2.

Пометки: **[владелец]** — решено владельцем; **[исполнитель]** — моё решение, владелец может его отменить; **[план]** — оставлено плану.

## 1. Что уже было и что меняется

Уже было (WP-32 / BL-54): порты → адаптеры → транспорт MOCK/LIVE (`registry/**` в `integration`), живые вызовы белого списка VAT, KRS, VIES и GUS BIR1 (SOAP), но URL белого списка указывал на старый хост, курсов валют не было вовсе, а проверки против настоящих реестров лежали только в тесте с тегом `live`. WS-9 делает четыре вещи: (1) переносит белый список на новый адрес; (2) добавляет курсы NBP (таблица A) с кэшем и правилом VAT; (3) закрывает каждый живой адаптер контрактным тестом на WireMock; (4) снимает доказательство живого вызова с хоста сборки. CEIDG и бюро долгов остаются заглушками **[владелец]**.

## 2. Белый список VAT: новый адрес

Проверка 14.12.2026 с хоста сборки (`curl`, §6): `wykazpodatnikowvat.mf.gov.pl/api/search/nip/…` отвечает 200 с тем же JSON, что и раньше (`result.subject.name`, `statusVat`, `accountNumbers`…), пути не изменились. Тестовый хост `wykazpodatnikowvat-test.mf.gov.pl` отвечает 200 той же формы (данные другие: настоящий NIP там даёт `subject: null`). WL2 (`/api2`) на основном хосте отвечает 404, поэтому его не используем: он возвращает только статус VAT на дату, а адаптеру нужны название, адрес, REGON, KRS и счета. Старый `wl-api.mf.gov.pl` по сообщению Минфина должен был перестать работать 01.12.2026, но 14.12.2026 ещё отвечает 200; на него код больше не смотрит.

Решения **[исполнитель]**:
- Значение по умолчанию `nexlify.integration.registries.live-urls.VAT_WHITELIST = https://wykazpodatnikowvat.mf.gov.pl` (`IntegrationProperties.DEFAULT_VAT_WHITELIST_URL`, `application.yaml`); переопределяется переменной `NEXLIFY_REGISTRIES_VAT_WHITELIST_URL` (тест: `https://wykazpodatnikowvat-test.mf.gov.pl`).
- Документация Минфина называет базу `https://…/api/`, а адаптер дописывает `/api/search/…` сам. Чтобы значение из документации нельзя было вставить неправильно, хвост `/` и `/api` срезается в `IntegrationProperties.Registries` (тест `whiteListBaseUrlAcceptsTheDocumentedApiSuffixAndDefaultsToTheNewHost`).
- Новое наблюдение: неизвестный NIP теперь даёт 200 и `subject: null`, а не 400; адаптер уже отвечал «не найден» на оба варианта (`WhiteListAdapter.check`), тест `whiteListUnknownTaxpayerAndErrors` фиксирует оба.

## 3. Курсы NBP

### 3.1. Где живёт

Новый пакет `integration.fx` (не отдельный сервис: ACL к внешним реестрам уже здесь; нового сервиса нет, как велит master-prompt §8). Кроме реестров KYB курсы не нужны ни `users`, ни `analytics` сейчас; потребитель — `billing` (§3.5), который сможет вызвать эндпоинт ниже по HTTP, не получая зависимости от `integration` в коде.

Слои: `FxRateSource` (порт) ← `NbpFxRateSource` (LIVE) / `MockFxRateSource` (MOCK); `FxRateCache` ← `JpaFxRateCache` (`fx_rates`, миграция V9); `FxRateService` (правила); `fx.web.FxRateController`; `fx.config.FxConfig`. Свойства — отдельный `FxProperties` (`nexlify.integration.fx.*`), чтобы не менять конструктор `IntegrationProperties`, который держат девять тестов.

### 3.2. Живой источник

`GET {base}/api/exchangerates/rates/A/{code}/{date}/?format=json`. База `https://api.nbp.pl` настраивается (`NEXLIFY_FX_NBP_URL`); адаптер принимает **только HTTPS** (http допустим только для loopback, чтобы заглушка в тесте могла быть без TLS) и никогда не строит хост из запроса; код валюты проверяется по `[A-Z]{3}`, дата — `LocalDate`. 404 = «в этот день таблицы нет» (выходной, праздник); 5xx, таймаут, не-JSON, пустой `rates`, дата в ответе не равна запрошенной → `FxUnavailableException` → 503 `DEPENDENCY_UNAVAILABLE`. Режим: `nexlify.integration.fx.mode` = `NEXLIFY_FX_MODE`, а если не задан — `NEXLIFY_REGISTRIES_MODE` (стенд по умолчанию MOCK) **[исполнитель]**.

MOCK даёт детерминированные курсы: база на валюту ±0,4 % в зависимости от дня, публикация только в рабочие дни по польскому календарю (включая Wigilię с 2025, Пасху и подвижные праздники) — тесты и демо видят тот же календарь, что и у NBP.

### 3.3. Курс на дату и обход выходных

`FxRateService.asOf(code, date)`: последний опубликованный курс на дату или раньше; идёт назад по дням не дальше `max-lookback-days` (10; между двумя таблицами NBP не бывает больше 5 дней: выходные плюс праздники). Не нашёл — 404 `FX_RATE_NOT_FOUND`. Валюта только из таблицы A (список из 32 кодов в коде; `PLN` = 1 без вызова) иначе 422 `FX_CURRENCY_UNSUPPORTED`; дата в будущем или раньше 02.01.2002 — 422 `FX_DATE_INVALID`. Без этого списка неизвестный код стоил бы 11 вызовов NBP на каждый запрос **[исполнитель]**.

### 3.4. Кэш по (источник, валюта, день)

Таблица `fx_rates (source, currency, rate_date, published, mid, table_no, fetched_at)`, PK по первым трём. Источник входит в ключ, чтобы курсы MOCK не попадали в LIVE и наоборот. Опубликованный курс не меняется никогда, поэтому хранится бессрочно. День без таблицы пишется как `published = false` **только если день уже закончился** (таблица за сегодня может появиться в 11:45–12:15); поэтому запрос «на сегодня» до обеда не отравляет кэш. Ошибки кэша не роняют запрос (только стоят один вызов).

### 3.5. Правило VAT и место применения

Польское правило (ст. 31a ustawy o VAT): для фактуры в иностранной валюте база и сумма налога пересчитываются по среднему курсу NBP **последнего рабочего дня, предшествующего дню возникновения обязанности по налогу** — сам день возникновения не берётся. `FxRateService.forVatTaxPoint(code, taxPoint)` = `asOf(code, taxPoint − 1)`. `convertForVat(code, taxPoint, net, vat)` округляет net и vat до 2 знаков, пересчитывает **каждую сумму отдельно** `HALF_UP` до гроша и складывает в брутто PLN (так требует фактура: сумма налога в PLN выводится из налога в валюте, а не из брутто).

Ищу места, где сейчас фиксированный или отсутствующий курс: `billing` хранит только PLN (`Invoice.currency = "PLN"`, `Fa3Builder` пишет `KodWaluty = PLN`, прямые продажи и их `InvoiceLine` не имеют валюты), `rfq.Rfq.currency` и `users.CreditLimit.currency` — тоже PLN, `platform-commons.Money` рассчитан на ту же валюту при сложении. Фиксированных курсов, которые надо заменить, нет; чужой валюты в счетах нет. Поэтому минимально осмысленное применение — **сервис пересчёта строки счёта в PLN для продавца и для портала**, а не изменение модели счёта:

- `GET /api/v1/integration/fx-rates/{currency}?date=` → `{currency, requestedDate, rateDate, mid, table, source}`;
- `GET /api/v1/integration/fx-rates/{currency}/vat-conversion?taxPoint=&net=&vat=` → те же поля курса и `net, vat, gross, netPln, vatPln, grossPln`.

Доступ: любой аутентифицированный пользователь (данные публичные), маршрут Gateway `/api/v1/integration/**` уже есть. **[исполнитель]**: валютные счета в `billing` (`KodWaluty`, `P_14_xW`, `KursWaluty`, PDF, расчёты) — отдельный поток, не часть WS-9; этот эндпоинт — то, что он вызовет. В интерфейсе портала виджета нет (нет экрана-потребителя); данные доступны по API.

### 3.6. Коды ошибок

| Код | HTTP | Когда |
|---|---|---|
| `FX_CURRENCY_UNSUPPORTED` | 422 | валюта не из таблицы A |
| `FX_DATE_INVALID` | 422 | дата в будущем или раньше 02.01.2002, нет `taxPoint` |
| `FX_RATE_NOT_FOUND` | 404 | за 10 дней назад ни одного курса |
| `DEPENDENCY_UNAVAILABLE` | 503 | NBP недоступен (существующий код) |
| `VALIDATION_FAILED` | 400 | дата не ISO, сумма не число |

Каталог `docs/contracts/error-codes.md` перегенерирован (`extract_error_codes.py --markdown`), один статус на код соблюдён.

## 4. Живые реестры без договора

| Реестр | Режим по умолчанию | LIVE | Основание |
|---|---|---|---|
| Белый список VAT | MOCK | да, ключ не нужен | §2 |
| VIES | MOCK | да, ключ не нужен | уже было |
| KRS | MOCK | да, ключ не нужен | уже было |
| GUS BIR1.1 | MOCK | тестовый сервер `wyszukiwarkaregontest.stat.gov.pl`, публичный ключ `abcde12345abcde12345` (профиль `local`; боевой ключ только из `NEXLIFY_REGISTRIES_REGON_KEY`) | уже было |
| NBP | MOCK | да, ключ не нужен | §3 |
| CEIDG, бюро долгов | MOCK | нет (нужен токен / договор) | **[владелец]** |

Включение: `NEXLIFY_REGISTRIES_MODE=LIVE` (реестры) и `NEXLIFY_FX_MODE` (курсы, наследует режим реестров). Стенд и CI остаются в MOCK.

## 5. Тесты

- **Контрактные на WireMock** (без сети, входят в `check`): `LiveRegistriesWireMockTest` (белый список: основной вызов, проверка счёта, неизвестный NIP, 400, 500; KRS: найден/404; VIES: валидный/невалидный/`MS_UNAVAILABLE`; GUS BIR1: вход, поиск, полный отчёт, PKD, выход по SOAP с записанными ответами) и `NbpFxRateSourceWireMockTest` (200, 404, 500, битое тело, пустой `rates`, не та дата, таймаут, HTTPS и валидация кода). Тела — форма настоящих ответов 14.12.2026.
- **Логика**: `FxRateServiceTest` (обход выходных, кэш «нет таблицы», правило VAT, округление, PLN, ошибки), `MockFxRateSourceTest`, `JpaFxRateCacheTest`, `FxRateControllerWebTest`; интеграционный `FxRatesMigrationIT` (V9 на PostgreSQL).
- **Живые** (отдельно, не в `check`): `./gradlew liveTest` в `backend/integration` (тег `live`: `LiveRegistriesSmokeTest`, `NbpLiveSmokeTest`).
- **E2E** `real-backend-e19-fx-rates.spec.ts`: выходной, правило налоговой даты, 422/400/401, на стенде через Gateway.
- Покрытие нового пакета `fx`: 98,9 % строк, 83,3 % ветвей (`fx.web`: 100 % / 75 %); `fx*` добавлен в ворота JaCoCo `integration` (ADR-020).

## 6. Доказательства живых вызовов

Хост сборки, 14.12.2026 (UTC 02:57–04:05), `curl` и `./gradlew liveTest`:

| Реестр | Запрос | Статус | Поле |
|---|---|---|---|
| Белый список (новый) | `GET https://wykazpodatnikowvat.mf.gov.pl/api/search/nip/7740001454?date=2026-12-14` | HTTP/2 200 | `result.subject.name = "ORLEN SPÓŁKA AKCYJNA"`, `statusVat = "Czynny"`, `regon = "610188201"` |
| Белый список, счёт | `…/api/check/nip/7740001454/bank-account/30102010260000140203550589` | 200 | `accountAssigned = "TAK"` |
| Белый список (тест) | `https://wykazpodatnikowvat-test.mf.gov.pl/api/search/nip/7740001454` | 200 | `subject = null` (тестовые данные) |
| Белый список (старый) | `https://wl-api.mf.gov.pl/api/search/nip/5260250995` | 200 | ещё отвечает; код его не использует |
| VIES | `GET https://ec.europa.eu/taxation_customs/vies/rest-api/ms/PL/vat/7740001454` | 200 | `isValid = true`, `name = "ORLEN SPÓŁKA AKCYJNA"` |
| KRS | `LiveRegistriesSmokeTest.krs` (`api-krs.ms.gov.pl`, KRS 0000028860) | PASSED | `legalName = ORLEN SPÓŁKA AKCYJNA`, `startDate = 2001-07-19` |
| GUS BIR1 test | `LiveRegistriesSmokeTest.regonBir1TestEnvironment` (вход 689 мс, вторая сессия 478 мс) | PASSED | `regon = 610188201`, `pkd = 19.20.Z`, `legalForm = S.A.` |
| NBP | `GET https://api.nbp.pl/api/exchangerates/rates/A/EUR/2026-12-11/?format=json` | HTTP/1.1 200 | `mid = 4.4788`, `no = 241/A/NBP/2026` |
| NBP, воскресенье | `…/EUR/2026-12-13/` | 404 | «Not Found - Brak danych» |
| NBP, правило VAT | `NbpLiveSmokeTest`: точка 2026-12-14 → | PASSED | курс 2026-12-11 |

`liveTest`: 6 тестов, 0 отказов (`LiveRegistriesSmokeTest` 4, `NbpLiveSmokeTest` 2).

## 7. Что не делается

- Валютные счета в `billing` и виджет курса в интерфейсе (§3.5).
- WL2 (`/api2`) и CEIDG/KRD/BIG: см. §2 и §4.
- Переключение стенда в LIVE: остаётся осознанным решением владельца; в MOCK стенд детерминирован для E2E.
