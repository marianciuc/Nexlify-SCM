# WS-6 «Парк партнёра» — дизайн

Дата: 08.12.2026. Основа: `dev@e5b0bf6d` (WS-0…WS-5 влиты), ветка `feat/ws6-partner-fleet`. Мастер-промпт:
`docs/superpowers/specs/2026-12-05-standalone-wms-master-prompt.md`, §5 WS-6 «Компания заводит свои машины, водителей и
депо и сама планирует свои рейсы (VRP, рейсы, приложение водителя, PoD). Жёсткая граница в обе стороны: платформа не
видит и не использует парк партнёра, партнёр не видит и не управляет парком платформы. Обязательны тесты изоляции на оба
направления. Партнёр возит своим транспортом и прямые продажи, и свои продажи на рынке (продавец выбирает „доставлю
сам“)» (пробел G7). §2 мастер-промпта называет провалом, даже если всё работает: «её машины видны платформе или парк
платформы виден ей; новый функционал ломает существующий маркетплейс и его E2E».
Опирается на WS-0 (модуль `TRANSPORT`, цена `PER_VEHICLE`), WS-2 (заказы покупателей, WZ), WS-1 (товар компании).

Владелец распорядился не ждать его решений. Каждое решение помечено **Решение** и принято исполнителем; все они
собраны в §18 и могут быть отменены владельцем. Вопросы, которые может решить только владелец, — в §19, у каждого
указано, что принято по умолчанию.

Сокращения путей: `LOG` = `backend/logistic/src/main/java/com/marianciuc/nexifly/logistic`,
`LMIG` = `backend/logistic/src/main/resources/db`, `INV` = `backend/inventory/src/main/java/com/marianciuc/nexifly/inventory`,
`IMIG` = `backend/inventory/src/main/resources/db`, `ORD` = `backend/orders/src/main/java/com/marianciuc/nexifly/orders`,
`USR` = `backend/users/src/main/java/com/marianciuc/nexifly/users`, `FE` = `frontend/src`.

## 1. Зачем

Сейчас доставка возможна только парком платформы. Таблицы `logistic` уже несут `carrier_company_id`, но все сервисы
читают один настроечный `logistics.carrier-company-id` (`LOG/config/LogisticsProperties.java:17`, по умолчанию
`…0001`). Роли планирования и водителя — только платформенные (`USR/support/Role.java:20-33`, `platformOnly = true`), а
изоляция в `logistic` держится не на коде, а на том, что `users` не выдаёт эти роли компаниям: любой пользователь
компании с ролью `LOGISTICS_*` сегодня управлял бы парком платформы (`SecurityConfig` проверяет только роли).

После WS-6 маленькая фирма со своим транспортом (на демо — Mega-Trade, база в Krakowie):
- включает модуль «Transport» в подписке, заводит депо, машины и водителей;
- получает свои отгрузки в пул: прямые продажи (WS-2) с доставкой «własnym transportem» и свои продажи на рынке, если
  покупатель в её зоне доставки;
- запускает VRP по кнопке, утверждает рейсы, назначает водителя; водитель ведёт рейс в том же приложении водителя,
  делает фото PoD; заказчик видит статус и PoD;
- видит, кто, когда и что менял в парке и в планировании;
- и не видит ни одной машины, водителя, рейса или отчёта платформы — так же как платформа не видит её.

## 2. Цели, не-цели, анти-цели

**Цели**
1. Перевозчик — атрибут каждой строки; один центральный резолвер области перевозчика из `TenantContext` вместо
   четырнадцати чтений настроечного id.
2. Модуль `TRANSPORT` даёт компании возможность `CARRY`, роли «Kierownik transportu» и «Kierowca», раздел «Transport».
3. Свой парк: депо, машины, водители (учётные записи через `users` и Keycloak), параметры планирования, ставки экипажа.
4. Свои рейсы: пул, VRP по кнопке, утверждение, назначение, документы рейса, карта, приложение водителя, PoD.
5. Доставка прямых продаж своим транспортом: адрес и режим доставки на заказе покупателя, отгрузка в пуле партнёра,
   статус и PoD на заказе.
6. «Dostawa własna» на рынке: продавец задаёт зону и цену, котировка выбирает перевозчика, заказ, сага, счета и
   уведомления работают.
7. Жёсткая граница в обе стороны, проверенная тестами изоляции на каждом эндпоинте и в E2E.
8. История «кто, когда, что» по парку, настройкам и прогонам.

**Не-цели (в бэклог, §16)**
- Доставка партнёром чужих грузов (партнёр как перевозчик для других продавцов), биржа рейсов.
- Межскладские перемещения (MM) своим парком; доки и окна погрузки для рейсов партнёра.
- Свои тарифы машин партнёра (ставки за км/час из глобального каталога классов машин).
- Лимит числа машин в тарифе и списание платы за машины (показ цены есть, оплата — WS-8).
- «Dostawa własna» в RFQ, раздельной закупке (split award) и пересчёте источников.
- Доступ покупателя прямой продажи (контрагента с аккаунтом на платформе) к статусу и PoD.
- Ручное создание отгрузки партнёром без заказа, частичная доставка частично выданного заказа.

**Анти-цели**
- Ни одна машина, водитель, депо, рейс, прогон, документ, позиция GPS или отчёт одной стороны не доступны другой ни
  чтением, ни записью, ни косвенно (ошибкой «номер занят», отличием 403 от 404, счётчиком в отчёте).
- Маркетплейс работает как раньше: отгрузки покупок, у которых продавец не возит сам, идут парку платформы;
  E2E e01–e16 проходят без правок.
- Никакой постоянной нагрузки на хост сборки: у партнёров нет расписания планирования, решатель партнёра ограничен.
- `PLATFORM_ADMIN` не получает «суперзрения» на парки партнёров (§5.2).

## 3. На что опирается дизайн

| Тема | На что опираемся | Что делает система |
| :-- | :-- | :-- |
| Изоляция арендаторов | Shared schema + discriminator column (row-level tenancy); OWASP ASVS V4 (access control: deny by default, проверка на сервере на каждом запросе), OWASP API Top 10 API1 BOLA | Область перевозчика из токена, все запросы к данным с `carrier_company_id`, чужой объект = 404 (§5.1–5.3) |
| Утечка существования | CWE-203 (observable discrepancy) | Уникальность «в пределах перевозчика», одинаковый ответ на чужое и несуществующее (§5.4) |
| Права | RBAC + capability (существующая модель BUY/SELL/CARRY/PLATFORM) | Роли компании, требующие `CARRY`; `CARRY` из модуля (§5.5, §5.6) |
| VRP | jsprit 2.0 (`LOG/planning/VrpSolver`), матрица GraphHopper с кэшем ячеек | Тот же решатель с ограничениями размера и времени для партнёров (§5.14) |
| Аудит | Append-only журнал с «до/после» (как `forecast_audit` WS-5) | `fleet_audit` (§5.16) |

## 4. Что есть в коде и что из этого следует

Проверено чтением кода 08.12.2026 (подробности — разведка WS-6).

- **Один перевозчик.** `props.carrierCompanyId()` читают: `ops/FleetService:74` (поиски по номеру и slug :134, :175),
  `planning/PlanningRunService:117` (:152, :389, :418), `ops/OperationsService:100`, `crew/CrewRatesService:76`,
  `ops/QuoteService:120-121`, `ops/DocumentService:126`, `ops/DockService:146,174,192-202,317`,
  `ops/TrackingService:63`, `shipment/ShipmentService:139,167` (каждая отгрузка получает перевозчика платформы),
  `messaging/LogisticsEventPublisher:29` (каждый конверт события — `tenantId` платформы), `web/ShipmentController:104,109`,
  `pod/PodPhotoService:272`. Уже по строке: `PlanningRunWorker:176, 616-632`, `trip/TripEditing:114`,
  `DockService:109, 349`.
- **Глобальные уникальности** (`LMIG/migration/V1__logistic_schema.sql`): `vehicles.slug`, `vehicles.plate`,
  `drivers.slug`, `drivers.email`, `drivers.user_id`, `trips.number`, `shipments.number`, `transport_documents.number`,
  `number_sequences.seq_key` (ключи `TR`, `DST/2026/12`, `CMR/…`, `sscc`, `seal`). `depots` уже уникальны по
  (`carrier_company_id`, `code`). `planning_params` и `crew_rates` — ключ по перевозчику.
- **Нескоупленные поиски.** `VehicleRepository.findByPlate/findBySlug`, `DriverRepository.findBySlug/
  findByEmailIgnoreCase/findByUserId`, `TripRepository.findByNumber`, `ShipmentRepository.findByNumber/findById`.
  Сервисы фильтруют после чтения; `FleetService:225` отвечает `EMAIL_TAKEN`, если e-mail есть у любого перевозчика,
  `PlanningRunService:328` и `DriverService:161` ищут по номеру без перевозчика.
- **Роли.** `LOG/common/Roles.LOGISTICS = hasAnyRole(LOGISTICS_PLANNER, LOGISTICS_OPERATOR, HUB_OPERATOR, PLATFORM_ADMIN)`,
  `DRIVER = hasRole('DRIVER')`, без проверки компании. В `users` роли парка — `platformOnly`, `EmployeeService:265-269`
  отклоняет их для компаний (`ROLE_NOT_ALLOWED_FOR_COMPANY`). `CARRY` компания получить не может
  (`CompanyService:113`, `KybService:290, 637-642`); `CompanyCapabilities.effective` оставляет `CARRY`, только если он
  записан в строке компании.
- **Тариф.** `PlanModule.TRANSPORT` есть, в `users/application.yaml:83-85` `available: false`, `pricing: PER_VEHICLE`;
  суммы за машину нет. Проекции `company_entitlements` в `logistic` нет (в `inventory`, `integration`, `analytics` — есть).
- **Водители.** `FleetService.inviteDriver:223` создаёт только строку `drivers` (`INVITED`); учётная запись в `users` не
  создаётся. `DriverService.currentDriver:131-148` связывает профиль по `user_id`, иначе — по e-mail при первом входе,
  без проверки компании.
- **События пользователей.** `USR/support/UserEvents`: `UserInvited`, `UserRolesChanged` (`userId`, `companyId`,
  `email`, `roles`, `active`); `setActive(false)` публикует `UserRolesChanged` c `active = false` — его не отличить от
  ещё не принятого приглашения.
- **Создание отгрузок — только рынок.** `ORD/saga/SagaMessages.createShipments:251-292` → `CreateShipments`
  (`logistics-commands`) с `quoteId`, `deliveryPriceNet`; котировка — `POST /api/v1/logistics/quotes`
  (`ORD/delivery/DeliveryQuoteService:296`, `LOG/ops/QuoteService`, тело `{sellerCompanyId, buyerCompanyId,
  pickupWarehouseId, lines, dropOff}`). Перемещения (`kind = TRANSFER`) тоже возит только платформа.
- **Счёт за доставку выставляет платформа.** `billing/invoice/InvoiceService.issueForOrder:118-126`: при
  `deliveryPriceNet > 0` счёт `TRANSPORT` от компании платформы; `OrderSagaOrchestrator.expectedInvoiceKinds:559`
  = `GOODS, TRANSPORT`. `analytics/profit/ProfitMartProjector:134-153` пишет `delivery_price_net` в выручку платформы.
- **Прямые продажи без доставки.** `sales_orders` (`IMIG/migration/V26`) — только `cp_name`, `cp_nip`, `cp_address`;
  `counterparties` (`V24`) — `street`, `postal_code`, `city`. `logistic` игнорирует события WS-2
  (`DirectTradeEventsIgnoredTest`). `ShipmentKind = {ORDER, TRANSFER}`.
- **Потребители `logistics-events`** различают `kind`: `ORD/messaging/SagaEventListener:107` пропускает `TRANSFER`,
  `billing/messaging/BillingMessageListener:62` берёт только `TRANSFER`; `notification` и `integration` используют
  `tenantId` конверта как запасной адресат (`EditionTwoRoutes:245,253,290,458`, `NotificationRouter:343`,
  `integration/events/DomainEventHandler:71`).
- **Отчёт экономии** (`analytics/logistics/LogisticsSavingsService`) суммирует все `PlanningRunCompleted` без фильтра
  перевозчика.
- **Фронтенд.** Пространства `logistics` (`/logistics`, роли PLN/DSP/HUB, `[PLATFORM, CARRY]`) и `driver` (`/driver`,
  DRV, `[PLATFORM, CARRY]`) в `FE/lib/access/workspaces.ts:73-93`; баннер «Panel logistyki platformy» зашит в
  `FE/routes/logistics/route.tsx`; `FE/workspaces/types.ts:24` — `module?: 'MARKET'`.
- **Миграции.** logistic: `V1…V8`, следующая `V9`; inventory: последняя `V30`, следующая `V31`; orders: `V15` → `V16`;
  users: `V13` (новая не нужна); analytics: `V7` → `V8`.

## 5. Решения

### 5.1 Перевозчик на строке и область перевозчика

**Решение.** `logistics.carrier-company-id` остаётся, но означает только «id перевозчика платформы»
(`LogisticsProperties.platformCarrierId()`, переименование метода; переменная окружения та же). Ни один сервис не
читает его для определения, чьи данные обрабатываются. Вместо этого — новый срез `LOG/carrier`:

- `CarrierScope` (record): `carrierId`, `kind` (`PLATFORM` | `PARTNER`), `actorId`, `actorEmail`; методы
  `requirePlatform()` и `owns(UUID carrierId)`.
- `CarrierScopeResolver.current()` — единственное место, где из `TenantContext` и ролей JWT получается область (§5.2).
- `CarrierScopeResolver.forDriver()` — область водителя: перевозчик его профиля `drivers` (§5.7).

Все сервисы получают `CarrierScope` параметром (контроллер вызывает резолвер один раз и передаёт дальше), а не
читают его сами — так область видна в сигнатуре и в тестах. Фоновые пути (слушатели команд и событий, задание
планирования) получают перевозчика из данных: отгрузка — из котировки или заказа (§5.11, §5.12), задание — область
платформы (`CarrierScope.platformSystem()`).

Почему не отдельные таблицы или схемы на партнёра: колонка уже есть во всех таблицах, решатель, матрица и экраны
одинаковы; отдельные схемы умножили бы миграции и сломали бы общий пул шаблонов. Почему не Hibernate-фильтр или RLS
Postgres: половина чтения — `JdbcTemplate` и нативные запросы, фильтр Hibernate их не покрывает, а RLS требует
передавать арендатора в соединение и меняет все тесты; явный параметр проще проверить ревью и тестом (§5.3).

### 5.2 Как определяется область

**Решение** (порядок проверок `CarrierScopeResolver.current()`):

| Вызывающий | Область | Иначе |
| :-- | :-- | :-- |
| роль `LOGISTICS_PLANNER`, `LOGISTICS_OPERATOR`, `HUB_OPERATOR` или `PLATFORM_ADMIN` и `company_id` = перевозчик платформы | `PLATFORM` | — |
| те же роли, но `company_id` ≠ перевозчик платформы | — | 403 `FLEET_ACCESS_DENIED` (закрывает нынешнюю дыру «роль без компании») |
| роль `FLEET_MANAGER` или `COMPANY_ADMIN`, в токене `CARRY`, компания не `PLATFORM` | `PARTNER`, `carrierId = company_id` | — |
| то же, но в проекции тарифа нет `TRANSPORT` | — | 402 `MODULE_NOT_ENABLED` (`module = TRANSPORT`) |
| `COMPANY_ADMIN` без `CARRY` | — | 402 `MODULE_NOT_ENABLED` (экран апгрейда) |
| прочие | — | 403 (`@PreAuthorize`) |

`PLATFORM_ADMIN` получает только область платформы: просмотра чужих парков нет ни у кого (анти-цель). Поддержка
партнёров — через базу данных, вне продукта (§19.2).

В `LOG/common/Roles` появляются наборы: `FLEET` = `hasAnyRole(LOGISTICS_PLANNER, LOGISTICS_OPERATOR, HUB_OPERATOR,
PLATFORM_ADMIN, FLEET_MANAGER, COMPANY_ADMIN)` для общих эндпоинтов (затем резолвер), `LOGISTICS` (как сейчас) +
`scope.requirePlatform()` для платформенных (§5.9), `DRIVER` = `hasAnyRole('DRIVER', 'FLEET_DRIVER')`.

### 5.3 Репозитории всегда с перевозчиком

**Решение.**
- Поиски по человеческим ключам заменяются на скоупленные: `findByCarrierCompanyIdAndPlate`,
  `…AndSlug`, `findByCarrierCompanyIdAndEmailIgnoreCase`, `TripRepository.findByCarrierCompanyIdAndNumber`,
  `ShipmentRepository.findByCarrierCompanyIdAndNumber`. Нескоупленные методы удаляются из интерфейсов (компилятор
  находит все вызовы). Остаются без перевозчика только `findByUserId` водителя (id учётной записи уникален и не вводится
  человеком), `findByOrderIdAndWarehouseId` и `findBySalesOrderId` (слушатели команд), `findById` — только через
  `CarrierGuard.load(repo, id, scope)`, который возвращает `NOT_FOUND`, если перевозчик чужой.
- Списки и отчёты (`OperationsService`, `DocumentService`, `TrackingService`, отчёты рейсов) берут перевозчика из
  `scope`, нативные запросы получают `:carrier` обязательным параметром.
- **Чужое = несуществующее**: объект другого перевозчика даёт тот же 404 `NOT_FOUND` с тем же телом, что и случайный
  id. Исключение — PoD и трекинг, где сторона заказа законно видит отгрузку чужого перевозчика (§5.15).
- **Защита от регресса** — обычный JUnit-тест `CarrierScopedRepositoriesTest` (не ArchUnit, хранилища не растут):
  рефлексией перебирает репозитории сущностей с полем `carrierCompanyId` и требует, чтобы каждый объявленный метод
  `find…/exists…/count…` содержал `CarrierCompanyId` или был в явном списке исключений с комментарием «почему».

### 5.4 Уникальность по перевозчику, `V9`

**Решение** (`LMIG/migration/V9__partner_fleet.sql`, существующие данные не меняются — все строки перевозчика `…0001`):
- `vehicles`: `UNIQUE (plate)`, `UNIQUE (slug)` → `UNIQUE (carrier_company_id, plate)`, `(carrier_company_id, slug)`;
  статус `RETIRED` (машина выведена: не планируется, не считается в цене), `retired_at`.
- `drivers`: `UNIQUE (slug)`, `UNIQUE (email)` → `(carrier_company_id, slug)`, уникальный индекс
  `(carrier_company_id, lower(email))`; `user_id` остаётся глобально уникальным; статус `INACTIVE`; `source`
  (`INVITATION` — платформенный путь, `ACCOUNT` — из `users`, §5.7).
- `trips`, `shipments`: `UNIQUE (number)` → `(carrier_company_id, number)`.
- `transport_documents`: новая колонка `carrier_company_id` (заполняется из `trips`, затем `NOT NULL`), `UNIQUE (number)`
  → `(carrier_company_id, number)`.
- Имена ограничений из `V1` — автоматические Postgres (`vehicles_plate_key` и т. п.); `V9` удаляет их через
  `ALTER TABLE … DROP CONSTRAINT IF EXISTS`, а план сначала сверяет фактические имена на стенде (`\d vehicles`).

Так `PLATE_TAKEN` и `EMAIL_TAKEN` срабатывают только внутри своего парка и не сообщают, что номер или e-mail есть у
кого-то другого (CWE-203). Один физический номер в двух парках — допустимое состояние (машина продана, ошибка ввода):
это лучше, чем утечка.

**Нумерация.** `NumberSequences.next(scope, key, floor)`: для платформы ключ прежний (`TR`, `DST/2026/12`, `CMR/…`) —
номера платформы продолжаются без скачка; для партнёра ключ `{carrierId}:{key}`. Префиксы партнёра другие, чтобы
человек не путал документы двух перевозчиков в одном заказе: отгрузки `DW/2026/12/0001` («dostawa własna»), рейсы
`TW-0001`, документы `CMR/…`, `LP/…` как у платформы (номер уникален в паре с перевозчиком). Глобальными остаются:
SSCC (`sscc`, GS1 требует уникальности серийного номера) и `planning_run_seq` (id прогона в URL; доступ проверяется по
перевозчику, §5.3) — их счётчики раскрывают только общий объём, а не данные парка (принято, §15.4).

### 5.5 Как компания получает возможность `CARRY`

**Решение: `CARRY` выводится из модуля `TRANSPORT`, как BUY/SELL выводятся из `MARKET` (WS-0).**
`CompanyCapabilities.effective(company, marketEnabled, transportEnabled)`: если `transportEnabled` — к выданным
возможностям добавляется `CARRY`; в строку компании `CARRY` не пишется. Платформа сохраняет записанный `CARRY` и не
зависит от модуля. `EmployeeService.companyRoles` проверяет роли по тем же действующим возможностям (сейчас —
`c.getCapabilities() ∪ requested`, добавляется выведенный `CARRY`).

`users/application.yaml`: `TRANSPORT.available: true`, новое поле `price-pln-per-vehicle: 39` (условная сумма, как у
планов WS-0). Модуль доступен на всех планах, включая Start: фирма с машинами — не обязательно большая фирма.
KYB не нужен сверх существующего (`CompanyCapabilities` уже требует `VERIFIED`).

Почему не выдача `CARRY` офицером KYB: модуль — продуктовая подписка, которую фирма включает сама, без ожидания
(анти-провал §2 мастер-промпта «ждать модерации»); возможность в токене нужна только для маршрутизации прав.

### 5.6 Роли компании

**Решение: две новые роли компании, `platformOnly = false`, требуют `CARRY`.**

| Роль (код) | Метка UI | Права |
| :-- | :-- | :-- |
| `FLEET_MANAGER` (`FLM`) | «Kierownik transportu» | весь раздел «Transport»: парк, водители, депо, параметры, ставки, пул, прогоны, рейсы, документы, карта, история, настройки «Dostawa własna» |
| `FLEET_DRIVER` (`FDR`) | «Kierowca» | только приложение водителя для своих рейсов |

`COMPANY_ADMIN` компании с `CARRY` имеет права `FLEET_MANAGER` (владелец маленькой фирмы делает всё сам).
Платформенные `LOGISTICS_PLANNER`, `LOGISTICS_OPERATOR`, `HUB_OPERATOR`, `DRIVER` не меняются и остаются
`platformOnly`: семантика «сотрудник платформы» не размывается, `SOD_CONFLICTS` и путь `inviteStaff` не трогаются.
Отдельная роль диспетчера партнёра (только исполнение рейсов) — бэклог: маленькой фирме хватает двух.

Роли появляются в: `USR/support/Role.java`, `FE/lib/access/roles.ts` (`RoleCode`, `ROLE_REQUIRED_CAPABILITIES`,
метки), обоих экспортах realm (`Configuration/keycloak/realm-export.json`,
`k8s/base/infra/keycloak/realm-export.json`) как realm-роли.

### 5.7 Учётные записи водителей

**Решение: учётную запись водителя создаёт `users` существующим приглашением сотрудника; `logistic` строит профиль
водителя из событий пользователей.**

1. «Kierowcy → Dodaj kierowcę» в разделе «Transport» вызывает существующий API приглашения сотрудника `users` с ролью
   `FLEET_DRIVER` (имя, e-mail, телефон). Пароль, Keycloak и активация — существующий путь (`EmployeeService.invite` →
   `acceptInvitation` → `KeycloakSync.activate`). Новой интеграции `logistic → users` нет.
2. `users` дополняет события `UserInvited`/`UserRolesChanged` полем `status` (`INVITED` | `ACTIVE` | `DEACTIVATED`,
   аддитивно, версия 1) — сейчас деактивацию не отличить от приглашения.
3. `logistic` слушает `user-events` (новая группа `logistic-user-events`, `IdempotentConsumer`): для пользователя
   компании (не платформы) с ролью `FLEET_DRIVER` — upsert `drivers` (`carrier = companyId`, `user_id`, `email`,
   `name`, `source = ACCOUNT`, статус `INVITED`/`ACTIVE`); роль снята или `DEACTIVATED` → `INACTIVE` (не назначается на
   рейс, приложение отвечает 404 `DRIVER_NOT_FOUND`; назначенные будущие рейсы остаются с пометкой «kierowca
   nieaktywny» для переназначения). Категории прав и депо водителя («kategorie», «depo») менеджер правит на карточке в
   `logistic`.
4. **Привязка только по `user_id`** для водителей партнёра. Привязка по e-mail при первом входе остаётся только для
   платформенного пути и только при совпадении перевозчика профиля с `company_id` токена — сейчас любой пользователь с
   ролью `DRIVER` и совпадающим e-mail получил бы чужой профиль.
5. Водители с единственной ролью `FLEET_DRIVER` не занимают место пользователя (`SubscriptionService.usedUsers`
   исключает их): водитель оплачивается через машины (`PER_VEHICLE`), а иначе Start с одним местом не позволил бы ни
   одного водителя.

Платформенный путь (`OperationsController` → `drivers/invitations`) для партнёра закрыт (`requirePlatform`), чтобы у
партнёра не было водителя без учётной записи.

### 5.8 Проекция тарифа в `logistic`, гейт и цена

**Решение.**
- Срез `LOG/carrier` получает `EntitlementsProjection` + таблицу `company_entitlements` (копия схемы
  `INV/plan/EntitlementsProjection` и `IMIG/migration/V12`: `version` ≥ сохранённой, `lockForCompany`), события
  `CompanyEntitlementsChanged` приходят той же группой `logistic-user-events`. Нет строки → Start без модулей.
  Заполнять существующими компаниями не нужно: `TRANSPORT` до WS-6 был недоступен.
- **Гейт — только модуль, без лимита машин.** Каждая операция области `PARTNER` проходит `requireModule(TRANSPORT)` в
  резолвере, включая приложение водителя и PoD: без модуля парк не работает целиком.
- **Выключить модуль нельзя, пока есть незавершённые рейсы** (`APPROVED`, `IN_PROGRESS`) или запланированные
  отгрузки: `SubscriptionService` спрашивает `logistic` внутренним эндпоинтом (шаблон `InventoryUsageClient`) и
  отвечает существующим 409 `PLAN_DOWNGRADE_BLOCKED` с числами. Иначе водитель остался бы посреди рейса без приложения.
- **Цена**: тот же эндпоинт отдаёт `activeVehicles`; экран подписки показывает «Transport: 2 pojazdy × 39 zł =
  78 zł/mies.», раздел «Transport → Flota» — ту же строку. Списания нет (WS-8).

Почему без лимита: `PER_VEHICLE` — цена за единицу, а не ступень тарифа; лимит понадобится, только если владелец
захочет «пакеты» (§19.4).

### 5.9 Что доступно партнёру, а что только платформе

**Решение.**

| Функция (контроллер) | Платформа | Партнёр |
| :-- | :-- | :-- |
| Машины, классы машин (каталог — только чтение), водители, депо (`OperationsController`, `FleetService`) | да | да, свои; приглашение водителя без учётной записи — нет (§5.7) |
| Параметры планирования, ставки экипажа (`PlanningController /planning/params`, `CrewRatesController`) | да | да, свои строки |
| Пул, прогоны, утверждение, перестановка, рейсы, назначение, отмена рейса | да | да |
| Документы рейса (CMR, лист загрузки, WZ-список), карта и позиции, отчёт рейсов | да | да, свои |
| Приложение водителя, PoD | да | да (`FLEET_DRIVER`) |
| Хабы, перемещения MM, доска доков и окна погрузки, рисковые отгрузки, тариф котировки, отчёт экономии | да | нет: 403 `FLEET_ACCESS_DENIED` |
| Расписание планирования 15:00 | да | нет (§5.14) |

Пути не меняются (`/api/v1/logistics/**`), Gateway не трогается. Рейсы партнёра не создают окон погрузки на доках
(`DockService` вызывается из `PlanningRunWorker` только для области платформы).

### 5.10 События и потребители

**Решение.**
- `LogisticsEventPublisher` берёт `tenantId` конверта из перевозчика отгрузки, рейса или прогона, а не из настройки.
  В полезную нагрузку всех событий отгрузки, `TripCompleted`, `PlanningRunCompleted`, `TransportDocumentIssued`
  аддитивно добавляются `carrierCompanyId` и `carrierKind` (`PLATFORM` | `PARTNER`); событиям отгрузки — `kind`
  (`ORDER` | `TRANSFER` | `DIRECT`), для `DIRECT` — `salesOrderId`, `salesOrderNumber`.
- **Правило потребителей**: события `kind = DIRECT` читает только `inventory` (§5.11). `orders`
  (`SagaEventListener:107`) пропускает всё, что не `ORDER`; `billing` уже берёт только `TRANSFER`; `notification`
  (`NotificationRouter`, `EditionTwoRoutes`) и `integration` пропускают `DIRECT` и больше не используют `tenantId`
  конверта `logistics-events` как адресата (адресаты — `sellerCompanyId`, `buyerCompanyId`, `ownerCompanyId`
  полезной нагрузки). Отгрузки `ORDER` партнёра идут обычным путём: сага заказа, уведомления покупателю и продавцу,
  вебхуки сторон работают без изменений.
- `analytics`: `planning_run_facts` получает `carrier_company_id` (`V8`, существующие строки — перевозчик платформы);
  отчёт экономии и платформенные KPI логистики фильтруют перевозчика платформы (`nexlify.analytics.platform-company-id` из той же переменной
  `PLATFORM_COMPANY_ID`, что у `billing`). Партнёр видит свою экономию в отчёте рейсов `logistic`, не в аналитике.
- Тесты «игнорирования» в каждом потребителе: `DirectShipmentEventsIgnoredTest` в `orders`, `billing`, `notification`,
  `integration`, `analytics` (по образцу `DirectTradeEventsIgnoredTest`).

### 5.11 Доставка прямых продаж своим транспортом

**Решение.**
- `inventory` `V31__sales_order_delivery.sql`: в `sales_orders` — `delivery_mode` (`PICKUP` по умолчанию |
  `OWN_FLEET`), `delivery_street`, `delivery_postal_code`, `delivery_city`, `delivery_lat`, `delivery_lng`,
  `delivery_date`, `delivery_window_from`, `delivery_window_to` (TIME, по умолчанию 08:00–16:00), `delivery_note`,
  `delivery_status` (`NONE` | `REQUESTED` | `READY` | `PLANNED` | `IN_TRANSIT` | `DELIVERED` | `FAILED` |
  `CANCELLED`), `shipment_number`, `delivered_at`. Существующие строки — `PICKUP`, `NONE`.
- Форма заказа покупателя: раздел «Dostawa» (виден, только если у компании `TRANSPORT`): «Odbiór własny» / «Dostawa
  własnym transportem»; адрес по умолчанию из контрагента; координаты — существующий `GET /api/v1/geo/geocode`
  (фронтенд), без координат подтвердить нельзя (422 `DELIVERY_ADDRESS_REQUIRED`). Бэкенд проверяет
  `requireModule(TRANSPORT)` своей проекцией.
- **События `inventory-events`** (новые типы, outbox, ключ `salesOrderId`, контракт в
  `docs/contracts/events/inventory-events.md`): `DirectDeliveryRequested` — при подтверждении заказа с `OWN_FLEET`
  (`salesOrderId`, `number`, `companyId`, `warehouseId`, `receiverName`, адрес, `lat`, `lng`, окно, `lines[productId,
  quantity]` в базовых единицах); `DirectDeliveryReady` — когда заказ стал `ISSUED` (вся WZ проведена);
  `DirectDeliveryCancelled` — отмена заказа или смена режима до планирования. `DirectSaleIssued` по-прежнему
  игнорируется `logistic` — `DirectTradeEventsIgnoredTest` остаётся верным без правок.
- `logistic`: `ShipmentKind.DIRECT`; `shipments` (`V9`) — `sales_order_id`, `sales_order_number`, уникальный индекс
  `(sales_order_id) WHERE kind = 'DIRECT'` (повтор события не создаёт вторую отгрузку). Перевозчик = `companyId` заказа,
  продавец = он же, покупатель на платформе неизвестен (`buyer_company_id = NULL`), номер `DW/…`, точка погрузки —
  `pickup_points` склада (проекция `WarehouseUpserted`), груз — существующий `LoadCalculator` по профилям товара.
  Статус `AWAITING_READINESS` → `READY_FOR_PLANNING` по `DirectDeliveryReady`. Отмена: до `PICKED_UP` — как
  `CancelShipments` (снимается с рейса), после — 409 в `inventory` (`SALES_ORDER_DELIVERY_LOCKED`, отмену заказа
  с отгрузкой в пути делают через возврат).
- Обратный путь: `inventory` слушает `ShipmentPlanned`, `ShipmentPickedUp`, `ShipmentDelivered`,
  `ShipmentDeliveryFailed`, `ShipmentCancelled` с `kind = DIRECT` (тот же слушатель, что для `TRANSFER`) и обновляет
  `delivery_status`, `shipment_number`, `delivered_at`. Карточка заказа показывает статус, рейс, ETA и ссылку на PoD.

Почему готовность по `ISSUED`: так же, как на рынке (`ShipmentReady` после выдачи), учёт склада и рейс не расходятся —
товар не уезжает без WZ. Частично выданный заказ ждёт; частичная доставка — бэклог.

### 5.12 «Dostawa własna» на рынке

**Решение: перевозчика выбирает котировка; строка котировки — источник истины для `CreateShipments`.**
- Настройки продавца в `logistic` (`self_delivery_settings`, ключ — перевозчик): `enabled`, `depot_code`, `radius_km`
  (по умолчанию 50), `base_price_net`, `price_per_km_net`, `lead_days` (1). Включить можно, только если есть депо,
  активная машина и активный водитель (422 `SELF_DELIVERY_NOT_READY`).
- `QuoteService.quote`: если у продавца `enabled`, модуль `TRANSPORT` в проекции, точка доставки ближе `radius_km` к
  депо (по прямой) и в запросе `allowSellerCarrier = true` — ответ `{quoteId, priceNet = base + perKm × km
  (км по существующей матрице депо → погрузка → доставка), carrier: {mode: "SELLER", companyId, name}, …}`;
  иначе — нынешняя котировка платформы с `carrier: {mode: "PLATFORM"}`. `delivery_quotes` (`V9`) получает
  `carrier_company_id` и `delivery_mode`.
- `orders` шлёт `allowSellerCarrier = true` только из котировки группы корзины (`DeliveryQuoteService.quote`). RFQ,
  split award, сравнение и пересчёт источников (`SourcingRequote`, `OfferComparisonService`) остаются на парке
  платформы (бэклог) — так не меняется ни один их тест.
- `ShipmentService.createShipments`: перевозчик = `delivery_quotes.carrier_company_id` по `quoteId`; нет котировки или
  поля → платформа (все текущие заказы и сиды). Команда `CreateShipments` аддитивно несёт `deliveryMode` для
  проверки; при расхождении с котировкой побеждает котировка, расхождение пишется в лог. Номер `DW/…`, отгрузка в пуле
  продавца; готовность — существующий `ShipmentReady` из `inventory`.
- **Платформа остаётся по умолчанию**: нет настройки, модуль выключен, адрес вне зоны, путь не корзина → парк
  платформы. Демо-зона Mega-Trade — 50 км от Krakowa, а все маркетплейсные E2E везут Mega-Trade в Gdańsk и Gdynię (§10)
  — их поведение не меняется.

### 5.13 Заказ, счета и выручка при доставке продавцом

**Решение.**
- `orders` `V16__order_delivery_mode.sql`: `delivery_quotes.delivery_mode`, `delivery_quotes.carrier_company_id`,
  `orders.delivery_mode` (`PLATFORM` по умолчанию). Котировка копируется в заказ при оформлении.
- `expectedInvoiceKinds(order)`: при `SELLER` — только `GOODS`. `IssueInvoices`: для `SELLER` стоимость доставки
  уходит строкой «Dostawa transportem sprzedawcy — zamówienie {nr}» в строки товара (`commissionRatePct = 0`, ставка
  НДС 23 %, единица `usł.`), а `delivery.priceNet = 0`. Код `billing` не меняется: счёт товара от продавца с этой
  строкой, счёта `TRANSPORT` от платформы нет, комиссии с доставки нет (§19.1).
- События заказа (`OrderSubmitted` и далее, `order-events.md`) аддитивно несут `deliveryMode`; `ProfitMartProjector`
  при `SELLER` пишет `delivery_price_net = 0` в выручку платформы и `delivery_solo_cost`/`alloc` не ждёт.
- Экраны: корзина и оформление — строка доставки «Transport sprzedawcy (Mega-Trade)» вместо «Transport Nexlify»;
  карточка заказа покупателя и продавца — то же; трекинг и PoD — как у обычной отгрузки.
- Выплата продавцу доставки — часть WS-8 (сейчас только прогноз `SellerFinanceService`); в прогнозе строка доставки
  учитывается как выручка продавца без комиссии.

### 5.14 Планирование партнёра и нагрузка

**Решение.**
- Свои `planning_params` (ключ — перевозчик; создаются по умолчанию при первом чтении: депо — первое депо партнёра,
  все классы его машин, лимит времени 10 с) и свои `crew_rates`.
- **Только ручные прогоны.** `logistics.planning.scheduler-enabled` обслуживает только перевозчика платформы.
- Ограничения прогона партнёра (настройки `logistics.partner.*`): лимит решателя ≤ 10 с (платформа — 20 с,
  `max-time-limit-s`); пул ≤ 80 отгрузок (422 `PLANNING_POOL_TOO_LARGE`); не чаще раза в 2 минуты на перевозчика
  (409 `PLANNING_RUN_TOO_SOON` с `nextAllowedAt`); одновременно решается не больше одного прогона всех партнёров
  (семафор в `PlanningRunWorker`; остальные ждут в `QUEUED`). Существующий `PLANNING_RUN_EXISTS` работает по
  перевозчику.
- **Матрица GraphHopper и `distance_cache` общие.** Кэш хранит расстояния между ячейками geohash-8 и версией графа,
  без перевозчика, адресов и id; он никогда не отдаётся через API. Общий кэш уменьшает нагрузку на GraphHopper.
  Отдельные кэши были бы дороже и ничего не скрывали.
- Классы машин (`vehicle_types`) — общий каталог только для чтения; ставки за км/час партнёра пока из каталога (бэклог —
  свои ставки). Каталог — справочник классов, а не парк, поэтому его видимость границу не нарушает.
- `PlanningRunWorker` берёт машины, водителей и депо только перевозчика прогона (уже по строке, `:176, :616-632`),
  пул — `ix_shipments_pool (carrier_company_id, pool_date)`.

На хосте сборки нет постоянной нагрузки: ни расписания, ни пересчёта на события; e17 запускает один прогон партнёра.

### 5.15 PoD и трекинг

**Решение.** `PodPhotoService` и `TrackingService` проверяют доступ по отгрузке, а не по настройке:

| Кто | `ORDER` | `DIRECT` |
| :-- | :-- | :-- |
| Сотрудник перевозчика отгрузки (область `PLATFORM` или `PARTNER` = `carrier_company_id`) | да | да |
| Водитель рейса (профиль `drivers` того же перевозчика, `user_id`) | да | да |
| Продавец, покупатель заказа | да | продавец (= перевозчик) |
| `PLATFORM_MODERATOR` (спор по заказу) | да, для любого перевозчика | нет |
| Сотрудник платформы с ролью логистики | только если перевозчик — платформа | нет |
| Остальные | 403 | 403 |

Модератор видит PoD покупки на рынке, доставленной продавцом, потому что спор по заказу — функция рынка; это фото
доставки, не данные парка (§19.3). Позиции GPS машины и данные водителя на трекинге покупателя не показываются
(как сейчас — только статус и ETA).

### 5.16 История «кто, когда, что»

**Решение.**
- `fleet_audit` (только добавление): `id`, `carrier_company_id`, `at`, `actor_id`, `actor_email`, `action`,
  `entity_type`, `entity_id`, `entity_label`, `before` JSONB, `after` JSONB. Действия: `VEHICLE_CREATED/UPDATED/RETIRED`,
  `DRIVER_LINKED/UPDATED/DEACTIVATED` (из событий — автор `system`, в `after` e-mail того, кто менял роли в `users`,
  если он есть в событии; иначе `users`), `DEPOT_SAVED`, `PARAMS_UPDATED`, `CREW_RATES_UPDATED`,
  `SELF_DELIVERY_UPDATED`, `RUN_REQUESTED/APPROVED/REJECTED`, `TRIP_ASSIGNED/REASSIGNED/CANCELLED`. Пишется в той же
  транзакции, что изменение.
- `planning_runs` (`V9`): `requested_by_id`, `requested_by_email`, `decided_by_email`.
- Экран «Transport → Historia zmian» (фильтры: тип объекта, автор, период) и панель «Historia» на карточках машины,
  водителя, депо и в настройках. Журнал скоуплен перевозчиком — платформа получает такую же историю своего парка
  бесплатно (панели в общих компонентах).

### 5.17 Фронтенд: раздел «Transport»

**Решение: новое пространство `transport` (`/transport`) поверх существующих фич логистики.**
- `FE/lib/access/workspaces.ts`: `transport` — роли `FLM`, `OWN`; возможности `['CARRY']`; скрыто для компаний с
  `PLATFORM`; `module: 'TRANSPORT'` (`FE/workspaces/types.ts`: `module?: 'MARKET' | 'TRANSPORT'`). `driver` — роли
  `DRV`, `FDR`, возможности `['CARRY']` (у платформы `CARRY` есть — её водители не замечают разницы).
  `PRIMARY_WORKSPACES`: `FLM → ['transport']`, `FDR → ['driver']`.
- Маршруты `FE/routes/transport/*` — тонкие обёртки над `features/logistics/*` (planner, runs, pool, routes, fleet,
  drivers, depots, documents, map, settings, reports) с `requireWorkspaceAccess('transport')`. Платформенные фичи
  (hubs, transfers, docks, at-risk, ecmr-реестр, savings) в меню партнёра не входят.
- Баннер: `CarrierBanner` из `useCarrierScope()` (`GET /api/v1/logistics/scope` → `{kind, companyName}`):
  «Panel logistyki platformy» для платформы и «Transport własny — {firma}» для партнёра; зашитый текст в
  `routes/logistics/route.tsx` заменяется компонентом.
- Новое: «Kierowcy → Dodaj kierowcę» (вызов API приглашения `users`, затем ожидание строки водителя, §5.7),
  «Ustawienia → Dostawa własna na rynku» (§5.12, карта зоны — круг вокруг депо), «Historia zmian» (§5.16), строка цены
  машин на «Flota».
- `inventory`: раздел «Dostawa» формы заказа покупателя и статус доставки на карточке (§5.11).
- `company/subscription`: модуль «Transport» больше не «wkrótce»; включение — существующий диалог; выключение с
  открытыми рейсами — сообщение `PLAN_DOWNGRADE_BLOCKED`.
- Тексты — польский основной, `en`/`ru` синхронны; пространство имён `transport` (`FE/locales/{pl,en,ru}/transport.json`).

### 5.18 Время

Даты рейсов и пула — Europe/Warsaw (`TimeSupport.ZONE`, как сейчас); окно доставки прямой продажи — локальное время
склада; `nextAllowedAt` и моменты аудита — `TIMESTAMPTZ`.

## 6. Данные

### 6.1 logistic, `V9__partner_fleet.sql`

```sql
-- per-carrier uniqueness (§5.4); constraint names verified on the stand before the plan task
ALTER TABLE vehicles DROP CONSTRAINT IF EXISTS vehicles_plate_key, DROP CONSTRAINT IF EXISTS vehicles_slug_key;
ALTER TABLE vehicles ADD CONSTRAINT uq_vehicles_carrier_plate UNIQUE (carrier_company_id, plate),
                     ADD CONSTRAINT uq_vehicles_carrier_slug UNIQUE (carrier_company_id, slug);
ALTER TABLE vehicles DROP CONSTRAINT IF EXISTS vehicles_status_check;
ALTER TABLE vehicles ADD CONSTRAINT vehicles_status_check CHECK (status IN ('AVAILABLE','ON_ROUTE','SERVICE','RETIRED')),
                     ADD COLUMN retired_at TIMESTAMPTZ;
ALTER TABLE drivers DROP CONSTRAINT IF EXISTS drivers_slug_key, DROP CONSTRAINT IF EXISTS drivers_email_key;
ALTER TABLE drivers ADD CONSTRAINT uq_drivers_carrier_slug UNIQUE (carrier_company_id, slug);
CREATE UNIQUE INDEX uq_drivers_carrier_email ON drivers (carrier_company_id, lower(email));
ALTER TABLE drivers DROP CONSTRAINT IF EXISTS drivers_status_check;
ALTER TABLE drivers ADD CONSTRAINT drivers_status_check CHECK (status IN ('ACTIVE','INVITED','INACTIVE')),
                    ADD COLUMN source VARCHAR(12) NOT NULL DEFAULT 'INVITATION' CHECK (source IN ('INVITATION','ACCOUNT')),
                    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE trips DROP CONSTRAINT IF EXISTS trips_number_key;
ALTER TABLE trips ADD CONSTRAINT uq_trips_carrier_number UNIQUE (carrier_company_id, number);
ALTER TABLE shipments DROP CONSTRAINT IF EXISTS shipments_number_key, DROP CONSTRAINT IF EXISTS shipments_kind_check;
ALTER TABLE shipments ADD CONSTRAINT uq_shipments_carrier_number UNIQUE (carrier_company_id, number),
                      ADD CONSTRAINT shipments_kind_check CHECK (kind IN ('ORDER','TRANSFER','DIRECT')),
                      ADD COLUMN sales_order_id UUID, ADD COLUMN sales_order_number VARCHAR(32);
CREATE UNIQUE INDEX uq_shipments_sales_order ON shipments (sales_order_id) WHERE kind = 'DIRECT';
ALTER TABLE transport_documents ADD COLUMN carrier_company_id UUID;
UPDATE transport_documents d SET carrier_company_id = t.carrier_company_id FROM trips t WHERE t.id = d.trip_id;
ALTER TABLE transport_documents ALTER COLUMN carrier_company_id SET NOT NULL,
                                DROP CONSTRAINT IF EXISTS transport_documents_number_key,
                                ADD CONSTRAINT uq_documents_carrier_number UNIQUE (carrier_company_id, number);
ALTER TABLE delivery_quotes ADD COLUMN carrier_company_id UUID,
                            ADD COLUMN delivery_mode VARCHAR(8) NOT NULL DEFAULT 'PLATFORM' CHECK (delivery_mode IN ('PLATFORM','SELLER'));
ALTER TABLE planning_runs ADD COLUMN requested_by_id UUID, ADD COLUMN requested_by_email VARCHAR(255),
                          ADD COLUMN decided_by_email VARCHAR(255);

CREATE TABLE company_entitlements (            -- copy of inventory V12 (§5.8)
    company_id UUID PRIMARY KEY, version BIGINT NOT NULL, plan VARCHAR(16) NOT NULL,
    modules TEXT NOT NULL DEFAULT '', features TEXT NOT NULL DEFAULT '',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now());

CREATE TABLE self_delivery_settings (          -- §5.12
    carrier_company_id UUID PRIMARY KEY, enabled BOOLEAN NOT NULL DEFAULT false,
    depot_code VARCHAR(16) NOT NULL, radius_km INT NOT NULL DEFAULT 50 CHECK (radius_km BETWEEN 5 AND 300),
    base_price_net NUMERIC(12,2) NOT NULL CHECK (base_price_net >= 0),
    price_per_km_net NUMERIC(8,2) NOT NULL CHECK (price_per_km_net >= 0),
    lead_days INT NOT NULL DEFAULT 1 CHECK (lead_days BETWEEN 0 AND 14),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_by VARCHAR(255), version BIGINT NOT NULL DEFAULT 0);

CREATE TABLE fleet_audit (                     -- §5.16, append-only
    id UUID PRIMARY KEY, carrier_company_id UUID NOT NULL, at TIMESTAMPTZ NOT NULL,
    actor_id UUID, actor_email VARCHAR(255) NOT NULL, action VARCHAR(32) NOT NULL,
    entity_type VARCHAR(16) NOT NULL, entity_id VARCHAR(64), entity_label VARCHAR(128),
    before JSONB, after JSONB);
CREATE INDEX ix_fleet_audit_carrier_at ON fleet_audit (carrier_company_id, at DESC);
CREATE INDEX ix_fleet_audit_entity ON fleet_audit (carrier_company_id, entity_type, entity_id);
```

Точная форма колонок `company_entitlements` копируется из `IMIG/migration/V12` (выше — набросок).

### 6.2 inventory, `V31__sales_order_delivery.sql`
Колонки §5.11 в `sales_orders` с `CHECK` на `delivery_mode` и `delivery_status`; индекс
`(company_id, delivery_status) WHERE delivery_mode = 'OWN_FLEET'` для списка «Do dostawy».

### 6.3 orders, `V16__order_delivery_mode.sql`
`delivery_quotes.delivery_mode`, `delivery_quotes.carrier_company_id`, `orders.delivery_mode` (§5.13).

### 6.4 users — без миграции
Роли хранятся строкой `app_users.roles VARCHAR(255)` без `CHECK` (`V9__identity_kyb_model.sql:52`), модули — в
подписке WS-0; новые роли и `CARRY` из модуля миграции не требуют.

### 6.5 analytics, `V8__planning_run_carrier.sql`
`planning_run_facts.carrier_company_id UUID NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001'` (все существующие
прогоны — платформа), затем `DROP DEFAULT`.

## 7. API

Все пути `logistic` — под `/api/v1/logistics/` (маршрут Gateway есть). Перевозчик — только из `CarrierScope` (§5.2);
ни один эндпоинт не принимает `carrierId` параметром.

### 7.1 Новые и изменённые эндпоинты `logistic`

| Метод и путь | Роли | Что |
| :-- | :-- | :-- |
| `GET /scope` | `FLEET`, `DRIVER` | `{kind, carrierId, companyName, module: {enabled}, activeVehicles, pricePerVehicle}` |
| существующие vehicles, drivers, depots, planning/*, trips/*, documents, reports, crew-rates, driver/*, pod/* | `FLEET` / `DRIVER` | теперь скоуплены (§5.3); у машин действие «Wycofaj» (`POST /vehicles/{slug}/retire`) |
| `GET /self-delivery` · `PUT /self-delivery` | `FLEET`, только `PARTNER` | настройки §5.12 (`version` — оптимистическая блокировка) |
| `GET /audit?entityType=&entityId=&actor=&from=&to=&limit=50` | `FLEET` | журнал §5.16 |
| `GET /planning/runs` | `FLEET` | + `requestedByEmail`, `decidedByEmail` |
| `POST /quotes` | `SYSTEM_INTERNAL` (как сейчас) | тело + `allowSellerCarrier`; ответ + `carrier {mode, companyId, name}` |
| `GET /api/v1/internal/logistics/companies/{companyId}/transport-usage` | `SYSTEM_INTERNAL` | `{activeVehicles, openTrips, openShipments}` для `users` (§5.8) |
| `drivers/invitations`, hubs, transfers, docks, dock-board, risk, savings-отчёт, тариф котировки | `LOGISTICS` + `requirePlatform` | для партнёра 403 `FLEET_ACCESS_DENIED` |

### 7.2 `inventory`
`POST/PUT /api/v1/inventory/sales-orders…` — тело + блок `delivery {mode, street, postalCode, city, lat, lng, date,
windowFrom, windowTo, note}`; ответ + `delivery {…, status, shipmentNumber, deliveredAt}`.
`GET /api/v1/inventory/sales-orders?deliveryStatus=` — фильтр «Do dostawy».

### 7.3 `orders`, `users`
- `orders`: представления котировки, корзины и заказа + `delivery.mode`, `delivery.carrierName`.
- `users`: каталог модулей (`PlanCatalogController`) + `pricePlnPerVehicle` у `TRANSPORT`; подписка + `transport:
  {activeVehicles, monthlyPln}` (из `transport-usage`); роли `FLEET_MANAGER`, `FLEET_DRIVER` в API сотрудников.

### 7.4 Ошибки

| Код | Статус | Когда |
| :-- | :-- | :-- |
| `FLEET_ACCESS_DENIED` | 403 | роль логистики платформы у компании, не являющейся платформой; партнёр на платформенном эндпоинте |
| `PLANNING_RUN_TOO_SOON` | 409 | прогон партнёра раньше 2 минут после предыдущего; `nextAllowedAt` |
| `PLANNING_POOL_TOO_LARGE` | 422 | в пуле партнёра больше 80 отгрузок на дату |
| `SELF_DELIVERY_NOT_READY` | 422 | включение «Dostawa własna» без депо, активной машины или активного водителя |
| `DELIVERY_ADDRESS_REQUIRED` | 422 | `inventory`: `OWN_FLEET` без адреса или координат |
| `SALES_ORDER_DELIVERY_LOCKED` | 409 | `inventory`: смена доставки или отмена заказа, когда отгрузка уже забрана |

Существующие: `MODULE_NOT_ENABLED` 402, `PLAN_DOWNGRADE_BLOCKED` 409 (выключение `TRANSPORT`), `NOT_FOUND` 404 (чужой
объект), `PLATE_TAKEN`, `EMAIL_TAKEN`, `DEPOT_CODE_TAKEN` 409 (теперь внутри парка), `PLANNING_RUN_EXISTS` 409,
`DRIVER_NOT_FOUND` 404, `ROLE_NOT_ALLOWED_FOR_COMPANY` 422. Таблица идёт в `docs/contracts/error-codes.md`
(`extract_error_codes.py --check`): один статус на код.

### 7.5 Изменения событий и команд (все аддитивны, версия 1)

| Где | Что |
| :-- | :-- |
| `logistics-events`: события отгрузки | `kind` (+ `DIRECT`), `carrierCompanyId`, `carrierKind`, `salesOrderId`, `salesOrderNumber`; конверт `tenantId` = перевозчик |
| `logistics-events`: `PlanningRunCompleted`, `TripCompleted`, `TransportDocumentIssued` | `carrierCompanyId`, `carrierKind` |
| `logistics-commands`: `CreateShipments` | `deliveryMode` |
| `inventory-events` | новые `DirectDeliveryRequested`, `DirectDeliveryReady`, `DirectDeliveryCancelled` |
| `order-events` | `deliveryMode` |
| `user-events`: `UserInvited`, `UserRolesChanged` | `status` |

Обновляются `docs/contracts/events/*.md` и JSON-схемы в `docs/contracts/events/schemas`.

## 8. Экраны

| ID | Путь | Кто | Содержание |
| :-- | :-- | :-- | :-- |
| SCR-T01 | `/transport/planner` | FLM, OWN | Пул на дату (свои `ORDER` и `DIRECT`, колонка «Źródło»: «Rynek ZAM/…» / «Sprzedaż ZS/…»), «Zaplanuj» (ручной прогон), список прогонов с автором; ограничение 2 мин — кнопка неактивна с подсказкой |
| SCR-T02 | `/transport/planner/runs/$runId` | FLM, OWN | Предложение: рейсы на карте, неназначенные, «Zatwierdź/Odrzuć» |
| SCR-T03 | `/transport/routes` (+ `$tripId`) | FLM, OWN | Рейсы, назначение машины и водителя, документы рейса |
| SCR-T04 | `/transport/fleet` (+ `$slug`) | FLM, OWN | Машины, «Dodaj pojazd», «Wycofaj», строка цены «N × 39 zł», панель «Historia» |
| SCR-T05 | `/transport/drivers` | FLM, OWN | Водители, статус (zaproszony / aktywny / nieaktywny), «Dodaj kierowcę» (§5.7), «Historia» |
| SCR-T06 | `/transport/depots` | FLM, OWN | Депо (код, адрес, точка на карте) |
| SCR-T07 | `/transport/map` | FLM, OWN | Свои машины и рейсы дня |
| SCR-T08 | `/transport/settings` | FLM, OWN | Параметры планирования, ставки экипажа, «Dostawa własna na rynku» (вкл., депо, радиус с кругом на карте, цена: база + за км, пример расчёта) |
| SCR-T09 | `/transport/history` | FLM, OWN | «Historia zmian»: кто, когда, что, до/после |
| SCR-T10 | `/transport/reports` | FLM, OWN | Отчёт рейсов (км, стоимость, доставлено/не доставлено) своего парка |
| — | `/driver/*` | DRV, FDR | Без изменений экранов; для FDR — рейсы своей компании |
| — | заказ покупателя (WS-2) | SAL, OWN | Раздел «Dostawa» и статус доставки с PoD |
| — | корзина / заказ рынка | BUY, SAL | «Transport sprzedawcy (Mega-Trade)» в строке доставки |
| — | `/company/subscription` | OWN | Модуль «Transport» включаемый, цена за машину, блокировка выключения |

Баннер раздела — «Transport własny — {firma}». Состояния: нет депо — пустое состояние с «Dodaj depo» первым шагом
(чек-лист: депо → машина → водитель → «Dostawa własna»); 402 — замок и `PlanUpgradeDialog`-аналог «Włącz moduł
Transport»; 403/404 — существующие страницы. Ширина 1280 и 1440 px проверяется в настоящем браузере.

## 9. Роли и тариф — сводка

| Возможность | Платформа (PLN/DSP/HUB/ADM на `…0001`) | Партнёр OWN/FLM (`CARRY` из `TRANSPORT`) | FDR | Компания без `TRANSPORT` |
| :-- | :-- | :-- | :-- | :-- |
| Свой парк, планирование, рейсы | свой | свой | — | 402 |
| Чужой парк | 404 | 404 | 404 | 404 |
| Платформенные функции (§5.9) | да | 403 | 403 | 403 |
| Приложение водителя | DRV | — | свои рейсы | — |
| «Dostawa własna» на рынке | — | да | — | — |
| Доставка прямой продажи | — | да (SAL/OWN оформляют заказ) | — | раздел скрыт, 402 |

## 10. Сиды (стенд, профиль `local`)

Демо-партнёр — **Mega-Trade** (`…0030`): уже продавец рынка с складами GDA1, GDY1 и KRK1 (`ul. Półłanki 18, Kraków`).
Парк размещается в Krakowie, чтобы зона «Dostawa własna» (50 км от Krakowa) не пересекалась с маркетплейсными E2E:
e01, e02, e04, e10 и golden path покупают у Mega-Trade с доставкой Bałtyk в Gdańsk/Gdynię (> 400 км) — эти отгрузки
остаются у платформы.

- `users` `R__users_demo_seed.sql`: подписка Mega-Trade + модуль `TRANSPORT`; пользователи `transport@megatrade.pl`
  (`FLEET_MANAGER`), `kierowca1@megatrade.pl`, `kierowca2@megatrade.pl` (`FLEET_DRIVER`), пароль `Demo1234!`;
  у Bałtyk — неосновная точка доставки «Sklep Kraków» (`ul. Mogilska 40, 31-546 Kraków`, координаты), не по умолчанию.
- Оба экспорта realm: realm-роли `FLEET_MANAGER`, `FLEET_DRIVER`; три пользователя с `company_id = …0030`;
  атрибут `company_capabilities` всех пользователей Mega-Trade + `CARRY` (иначе до первой синхронизации раздел не
  виден). Синхронность двух экспортов проверяет существующий тест/скрипт, если есть, иначе — `diff` по ролям и
  пользователям в задаче плана.
- `logistic` `R__logistic_demo_seed.sql` (ids `e6…`): `company_entitlements` Mega-Trade (`TRANSPORT`, `version = 0`);
  депо `KRK` (Kraków, Półłanki 18); машины `KR 7M201` (furgon) и `KR 5T118` (skrzyniowy) с `carrier = …0030`;
  водители, привязанные к `user_id` двух водителей (`source = ACCOUNT`, `ACTIVE`); `planning_params` и
  `self_delivery_settings` (вкл., `KRK`, 50 км, 60,00 + 2,20 zł/км); одна завершённая поездка `TW-0001` с одной
  доставленной отгрузкой `DIRECT` (история и отчёт не пустые); строки `fleet_audit` для них.
- `inventory`: заказ покупателя Mega-Trade `ZS/…` с `OWN_FLEET`, адрес в Krakowie, выданный WZ — исходник `TW-0001`;
  при необходимости контрагент с адресом в Krakowie (новый сид `V918__seed_partner_delivery.sql`).
- Платформенные сиды не меняются (все строки остаются `…0001`).

## 11. Проверка

### 11.1 Юнит
- `CarrierScopeResolver`: каждая строка таблицы §5.2 (роль × компания × `CARRY` × модуль), `PLATFORM_ADMIN` на
  платформе и вне её.
- `NumberSequences`: ключи платформы прежние, у партнёра префикс и свой счётчик, SSCC глобальный.
- `QuoteService`: внутри/вне радиуса, на границе, без модуля, без `allowSellerCarrier`, выключенная настройка, цена
  `base + km × perKm` с округлением.
- `CompanyCapabilities.effective` (4 сочетания модулей), `EmployeeService.companyRoles` с `FLEET_*`,
  `usedUsers` без водителей.
- `expectedInvoiceKinds` и строки `IssueInvoices` для `SELLER`.
- `CarrierScopedRepositoriesTest` (§5.3).

### 11.2 Интеграционные (Testcontainers + Kafka)
- **`CarrierIsolationIT` (logistic) — обязательный, оба направления.** Две компании-перевозчика: платформа (`…0001`) и
  партнёр. Для каждого эндпоинта §7.1 (параметризованно по списку из `RequestMappingHandlerMapping`, чтобы новый
  эндпоинт без теста ронял проверку): список не содержит чужих объектов; чтение/изменение чужого id, slug, номера → 404
  с тем же телом, что у случайного; платформенные эндпоинты для партнёра → 403. Отдельные случаи утечек:
  создание машины с номером, который есть у другого → 201; водитель с e-mail чужого → без `EMAIL_TAKEN`;
  `trips/{номер чужого}` → 404 при совпадающем номере в своём парке (свой возвращается); PoD чужой отгрузки → 403;
  трекинг; прогон платформы не берёт машины, водителей и отгрузки партнёра и наоборот; задание 15:00 не создаёт прогонов
  партнёра; `tenantId` и `carrierCompanyId` событий = перевозчик.
- `user-events` → `drivers`: приглашение, активация, снятие роли, деактивация, повтор события, пользователь платформы
  с `FLEET_DRIVER` игнорируется; привязка по e-mail к чужому перевозчику невозможна.
- `DirectDeliveryRequested/Ready/Cancelled` → отгрузка `DIRECT`, повтор, отмена до/после `PICKED_UP`;
  `DirectTradeEventsIgnoredTest` зелёный без правок.
- `CreateShipments` с котировкой `SELLER` → перевозчик продавца; без котировки → платформа; сага заказа доходит до
  `DELIVERED` на отгрузке партнёра (`SagaMessagingIntegrationTest`-образец).
- Ограничения прогона партнёра: семафор, 2 минуты, 80 отгрузок, лимит 10 с.
- `users`: выключение `TRANSPORT` с открытым рейсом → 409 (WireMock `logistic`); `inventory`: события, статус доставки,
  гейт модуля; `orders`: `V16`, счета; `analytics`: savings без прогонов партнёра; `DirectShipmentEventsIgnoredTest` в
  каждом потребителе (§5.10).

### 11.3 Фронтенд (vitest)
Пространства и гейты (`transport`, `driver` для FDR, скрытие для платформы и без модуля), баннер, «Dodaj kierowcę»,
«Dostawa własna» (форма, пример цены), раздел «Dostawa» заказа, строка доставки рынка, история, `e2e/routes.spec.ts`
(таблицы гейтов строк 8-9, 84-90 + новые маршруты), честность фикстур.

### 11.4 E2E e17 (настоящий бэкенд)
`frontend/e2e/real-backend-e17-partner-fleet.spec.ts` по образцу e13/e16 (`E17_RUN`, `track5xx`, `dltTotals`,
скриншоты в `docs/superpowers/w2-screens/`). Одна фирма-партнёр (сид Mega-Trade), состояние, которое трогает только
e17 (пул Mega-Trade, зона Krakowa).

*Часть A — изоляция, партнёр → платформа.*
1. `transport@megatrade.pl` → «Transport»: баннер «Transport własny — Mega-Trade», во «Flota» ровно машины
   Mega-Trade (`KR …`), ни одного номера платформы (список номеров платформы берётся API платформенного входа).
   Скриншот `e17-01-fleet`.
2. API партнёром: `GET vehicles/{slug машины платформы}` → 404; `trips/TR-0412` → 404; `planning/runs/{id прогона
   платформы}` → 404; PoD фото платформенной остановки → 403; hubs, transfers, dock-board → 403
   `FLEET_ACCESS_DENIED`; `POST vehicles` с номером машины платформы → 201, затем «Wycofaj» (уборка).

*Часть B — прямая продажа своим транспортом.*
3. `sales@megatrade.pl`: заказ покупателя контрагенту в Krakowie, «Dostawa własnym transportem», адрес геокодирован,
   подтвердить → статус «Zlecona»; WZ → «Gotowa do planowania». Скриншот `e17-02-sales-order`.

*Часть C — «Dostawa własna» на рынке.*
4. `purchaser@baltyk.pl`: товар Mega-Trade в корзину, точка «Sklep Kraków» → строка доставки «Transport sprzedawcy
   (Mega-Trade)», цена по формуле; оформить и оплатить (путь e01). Скриншот `e17-03-checkout`.
5. Счета заказа: только `GOODS` от Mega-Trade со строкой доставки, `TRANSPORT` от платформы нет.

*Часть D — план и исполнение.*
6. `transport@megatrade.pl`: пул на дату содержит обе отгрузки (`DW/…` из ZS и из ZAM); «Zaplanuj» → предложение на
   машинах `KR …` → «Zatwierdź» → рейс `TW-…`; назначить `kierowca1`. Повторное «Zaplanuj» сразу →
   `PLANNING_RUN_TOO_SOON`. Скриншот `e17-04-run`.
7. `kierowca1@megatrade.pl` → `/driver/today`: рейс `TW-…`; погрузка, доставка обеих остановок, фото PoD.
   Скриншот `e17-05-driver`.
8. Bałtyk: заказ «Dostarczono», PoD открывается; заказ ZS Mega-Trade — «Dostarczono» с PoD.

*Часть E — изоляция, платформа → партнёр.*
9. `planner@nexlify.pl` → `/logistics/fleet`, пул, рейсы, карта: нет `KR …`, `TW-…`, `DW/…`; API платформы:
   `vehicles/{slug партнёра}`, `trips/TW-…`, прогон партнёра → 404; PoD отгрузки `DW/…` → 403. Отчёт экономии
   `analytics` не изменился после прогона партнёра (число прогонов до/после). Скриншот `e17-06-platform`.
10. `admin@agropol.pl` (без `TRANSPORT`): раздела «Transport» нет, `GET /logistics/vehicles` → 402.
11. «Historia zmian» партнёра: `RUN_APPROVED`, `TRIP_ASSIGNED` с e-mail `transport@megatrade.pl`. Ни одного 5xx, ни
    одного сообщения в `*.DLT`.

E2E e01–e16 — без правок (проверяется полным прогоном `scripts/remote.sh e2e`).

### 11.5 Ворота
`scripts/remote.sh check logistic users inventory orders analytics billing notification integration`; JaCoCo ≥ 75 %
строк и ветвей — в `backend/logistic/build.gradle` `coverageIncludes` добавляется
`com.marianciuc.nexifly.logistic.carrier*`; ArchUnit без роста (новый срез `carrier` зависит только от `common`,
`config`, commons; остальные срезы зависят от него, циклов нет); коды ошибок; контракты (`check_contracts.sh`);
замороженный OpenAPI `logistic.json`, `inventory.json`, `orders.json`, `users.json` — аддитивно и осознанно;
`frontend-api-map.md`; CI `frontend`, `k8s` (новые переменные `logistics.partner.*` и
`PLATFORM_COMPANY_ID` для analytics).

## 12. Совместимость с маркетплейсом

- Отгрузка получает перевозчика продавца только при котировке `SELLER`; все существующие заказы, сиды и пути без
  котировки `SELLER` — платформа. Номера, ключи последовательностей и данные платформы не меняются.
- Сага, `CreateShipments`, `ShipmentReady`, `CancelShipments` — те же; новое поле команды необязательно.
- Потребители получают только аддитивные поля; `DIRECT` отсекается правилом §5.10 с тестами.
- Роли и путь платформенного водителя не меняются; привязка по e-mail стала строже только для чужого перевозчика.
- RFQ, split award, пересчёт источников — парк платформы.

## 13. Порядок работ и риски

Порядок (16 задач плана):
1. logistic: `V9`, скоупленные репозитории, `NumberSequences` по перевозчику, `CarrierScopedRepositoriesTest`.
2. logistic: срез `carrier` — `CarrierScope`, резолвер, проекция тарифа, слушатель `user-events` (тариф), `Roles`,
   `GET /scope`, `FLEET_ACCESS_DENIED`.
3. logistic: перевод всех 14 читателей настройки на `CarrierScope`, платформенные эндпоинты, PoD и трекинг (§5.15);
   `CarrierIsolationIT` обе стороны.
4. logistic: события с перевозчиком; потребители (`orders`, `notification`, `integration`, `billing`) — правило `kind`,
   отказ от `tenantId` как адресата; `analytics` `V8` и фильтр экономии; тесты игнорирования.
5. logistic: ограничения прогонов партнёра, расписание только платформы, параметры по умолчанию, без доков.
6. logistic: `fleet_audit`, авторство прогонов, `GET /audit`.
7. users: роли `FLEET_*`, `CARRY` из `TRANSPORT`, модуль доступен, цена за машину, места без водителей, `status` в
   событиях, блокировка выключения через `transport-usage`; оба экспорта realm.
8. logistic: профили водителей из `user-events`, привязка только по `user_id`, закрытие платформенных приглашений для
   партнёра.
9. inventory: `V31`, раздел доставки заказа, гейт модуля, события `DirectDelivery*`, приём событий отгрузки `DIRECT`.
10. logistic: отгрузки `DIRECT` (создание, готовность, отмена, публикация).
11. Фронтенд: роли, пространства `transport`/`driver`, маршруты, баннер, меню, i18n.
12. Фронтенд: экраны T01–T10 (повторное использование), «Dodaj kierowcę», история, цена; раздел «Dostawa» заказа.

    **— Линия отсечения —** задачи 1–12 + 15–16 без части C e17 дают WS-6 с изоляцией, своим парком и доставкой прямых
    продаж. Если время кончается, задачи 13–14 («Dostawa własna» на рынке) уходят в WS-6b; изоляция (1–4) и тесты обоих
    направлений не отсекаются никогда.

13. logistic: `self_delivery_settings`, котировка с перевозчиком, `delivery_quotes`, перевозчик в `CreateShipments`.
14. orders + analytics + фронтенд: `V16`, режим доставки в заказе, счета (строка без комиссии), `deliveryMode` в событиях,
    выручка платформы; строка доставки в корзине и заказе; настройки T08.
15. Сиды (users, logistic, inventory, оба realm) и проверка на стенде (`scripts/remote.sh up`): e01–e16 зелёные.
16. e17, скриншоты, ворота, контракты, OpenAPI, `frontend-api-map.md`, vault (заметки 26, 61; ADR в 28 — «перевозчик
    на строке, область из токена, чужое = 404»; изоляция для главы 4).

Риски: (1) пропущенный читатель области — смягчение: удаление нескоупленных методов (компилятор), тест репозиториев,
параметризованный `CarrierIsolationIT` по всем маршрутам; (2) потребители, адресующие по `tenantId` конверта, после
смены `tenantId` разошлют уведомления не тем — смягчение: задача 4 до задачи 10, тесты адресатов в `notification`;
(3) имена ограничений `V1` отличаются от ожидаемых — `V9` упадёт на стенде, а applied-миграция неизменяема: имена
сверяются до коммита `V9`; (4) параллельные E2E пересекаются по Mega-Trade — смягчение: зона Krakowa и отдельные
точки доставки (§10); (5) Keycloak: два экспорта расходятся — задача 7 сверяет их `diff`; (6) нагрузка решателя —
семафор и лимиты §5.14.

## 14. Примеры с цифрами (входят в тесты)

### 14.1 Котировка «Dostawa własna»
Депо KRK (50,0275; 20,0167), точка «Sklep Kraków» (50,0700; 19,9600): по прямой ≈ 6,1 км ≤ 50 → `SELLER`. Матрица
депо → склад KRK1 (0 км, тот же адрес) → точка: 8,4 км. Цена = 60,00 + 2,20 × 8,4 = 78,48 zł netto. Точка Gdańsk
(54,3721; 18,6738): ≈ 488 км > 50 → котировка платформы.

### 14.2 Счета заказа с доставкой продавца
Товар 10 × 18,00 = 180,00, комиссия 5 % = 9,00. Доставка 78,48 строкой в счёте товара, `commissionRatePct = 0`:
счёт `GOODS` Mega-Trade netto 258,48, НДС 23 % = 59,45, brutto 317,93; комиссия 9,00 (только с товара); счёта
`TRANSPORT` нет; `platform_revenue_facts.delivery_price_net = 0`.

### 14.3 Номера
Платформа: следующий рейс `TR-0413` (ключ `TR`). Партнёр: первый рейс `TW-0001` (ключ `{…0030}:TW`), первая отгрузка
`DW/2026/12/0001` (ключ `{…0030}:DW/2026/12`). У обоих может быть `CMR/2026/12/0001` — уникальность в паре с
перевозчиком.

### 14.4 Ограничение прогона
Прогон партнёра в 10:00:00 → следующий не раньше 10:02:00; запрос в 10:01:30 → 409, `nextAllowedAt =
10:02:00+01:00`. Два партнёра нажали одновременно → второй `QUEUED`, решается после первого.

## 15. Review focus — пять мест, где вероятнее всего ошибка

1. **Пропущенная область.** Нативный запрос или `findById` без перевозчика, метод, читающий
   `platformCarrierId()` для «своих» данных, новый эндпоинт без резолвера. Проверять: grep `platformCarrierId` — только
   резолвер, `QuoteService` (котировка платформы), задание 15:00, сид; `CarrierIsolationIT` по всем маршрутам.
2. **Разное поведение чужого и несуществующего.** 403 вместо 404, другое тело, `PLATE_TAKEN` по чужому номеру, разное
   время ответа из-за другого пути. Проверять: тест сравнивает тела ответов чужого и случайного id.
3. **Адресаты событий.** После смены `tenantId` конверта `notification`/`integration` могут уведомить партнёра о
   своём же заказе дважды или платформу — о чужом. Проверять: тесты адресатов на `ORDER` с перевозчиком-партнёром
   и на `DIRECT`.
4. **Счета и деньги.** Строка доставки с комиссией, счёт `TRANSPORT` от платформы при `SELLER`, доставка в выручке
   платформы, расхождение `totalGross`. Проверять: §14.2 точными числами в `orders` и `billing`-интеграции.
5. **Водитель не своей компании.** Привязка по e-mail, `FLEET_DRIVER` у платформы, деактивированный водитель с
   действующим рейсом, повтор `UserRolesChanged` после `DEACTIVATED`. Проверять: тесты §11.2 про `user-events`.

## 16. Бэклог (сознательно не делаем)

Партнёр как перевозчик чужих грузов и биржа рейсов; MM своим парком; доки и окна погрузки партнёра; свои ставки км/час
партнёра; лимиты числа машин и списание платы (WS-8); «Dostawa własna» в RFQ, split award и пересчёте источников;
зона доставки по почтовым индексам или нескольким депо; отдельная роль диспетчера партнёра; ручная отгрузка без заказа;
частичная доставка; доступ покупателя-контрагента прямой продажи к статусу и PoD; уведомления покупателю прямой
продажи по e-mail; просмотр парков партнёров для поддержки платформы; курьеры (WS-7) как третий перевозчик в той же
котировке.

## 17. Что оставлено плану

Точные имена классов внутри `carrier`, способ передачи `CarrierScope` (аргумент или `@RequestScope`-бин, если
аргумент слишком шумный — решение с тем же тестом), тексты и иконки, точные ключи i18n, раскладка JSON аудита,
фактические имена ограничений `V1`, способ ожидания проекций в e17. Всё остальное — решения, а не предложения.

## 18. Решения исполнителя (владелец может отменить)

1. Перевозчик — колонка каждой строки; `logistics.carrier-company-id` означает только «перевозчик платформы»; область перевозчика — срез `LOG/carrier`, параметр всех сервисов (§5.1).
2. Область из токена: платформенные роли только на компании платформы (иначе 403), партнёр — `FLEET_MANAGER`/`COMPANY_ADMIN` + `CARRY` + `TRANSPORT`; `PLATFORM_ADMIN` не видит парки партнёров (§5.2).
3. Репозитории всегда с перевозчиком, нескоупленные поиски удалены, чужое = 404 как несуществующее, тест-рефлексия вместо ArchUnit (§5.3).
4. `V9`: уникальность номера, slug, e-mail, номеров рейсов, отгрузок и документов в пределах перевозчика; счётчики партнёра со своим ключом и префиксами `DW/`, `TW-`; SSCC и id прогонов глобальны (§5.4).
5. `CARRY` выводится из модуля `TRANSPORT` (как BUY/SELL из `MARKET`), не записывается в компанию; модуль доступен на всех планах, 39 zł за машину — только показ (§5.5).
6. Роли компании `FLEET_MANAGER` (FLM) и `FLEET_DRIVER` (FDR) требуют `CARRY`; `COMPANY_ADMIN` с `CARRY` — права менеджера; платформенные роли не меняются (§5.6).
7. Водитель — сотрудник, приглашённый существующим путём `users`/Keycloak; `logistic` строит профиль из `user-events` (+ поле `status`), привязка только по `user_id`; водители не занимают места (§5.7).
8. Проекция тарифа в `logistic` (копия `inventory`); гейт — только модуль, без лимита машин; выключение модуля блокируется при открытых рейсах (`PLAN_DOWNGRADE_BLOCKED`) (§5.8).
9. Партнёру доступны парк, водители, депо, параметры, ставки, пул, прогоны, рейсы, документы, карта, отчёт рейсов, приложение водителя, PoD; хабы, MM, доки, риски, тариф, экономия, расписание — только платформе (§5.9).
10. `tenantId` событий = перевозчик, в полезной нагрузке `carrierCompanyId`/`carrierKind`/`kind`; `DIRECT` читает только `inventory`; отчёт экономии — только перевозчик платформы (§5.10).
11. Доставка прямой продажи: режим и адрес на заказе (`V31`), события `DirectDelivery*`, отгрузка `DIRECT` готова после полной WZ, статус обратно в заказ; `DirectTradeEventsIgnoredTest` без правок (§5.11).
12. «Dostawa własna»: настройка продавца (депо, радиус 50 км, база + за км); перевозчика выбирает котировка корзины; строка котировки — источник истины для `CreateShipments`; RFQ/split — платформа (§5.12).
13. При доставке продавцом счёта `TRANSPORT` нет, доставка — строка счёта товара без комиссии; выручка платформы без доставки; `billing` не меняется (§5.13).
14. Партнёр планирует только вручную: свои параметры, ≤ 10 с, ≤ 80 отгрузок, раз в 2 минуты, один решатель партнёров одновременно; матрица и кэш GraphHopper общие; каталог классов машин общий (§5.14).
15. PoD и трекинг по отгрузке: перевозчик, водитель, стороны заказа; модератор — для `ORDER` любого перевозчика; логистика платформы — только своих (§5.15).
16. История: `fleet_audit` с «до/после» и авторство прогонов, экран «Historia zmian» и панели на карточках (§5.16).
17. Фронтенд: пространство `transport` поверх фич логистики с нейтральным баннером; `driver` для FDR; `/logistics` платформы не меняется (§5.17).
18. Демо-партнёр — Mega-Trade с парком в Krakowie и зоной 50 км, чтобы маркетплейсные E2E не менялись; пользователи в обоих экспортах realm (§10).
19. Изоляция доказывается `CarrierIsolationIT` по всем маршрутам в обе стороны и E2E e17 (части A и E) (§11).
20. Линия отсечения: «Dostawa własna» на рынке (задачи 13–14) может уйти в WS-6b; изоляция и её тесты — никогда (§13).

## 19. Вопросы, на которые может ответить только владелец

1. **Кто выставляет счёт за доставку, если продавец везёт сам, и берёт ли платформа комиссию с доставки?**
   *По умолчанию:* продавец, строкой своего счёта за товар; комиссии с доставки нет.
2. **Нужен ли платформе (поддержке, администратору) хоть какой-то просмотр парков партнёров?** *По умолчанию:* нет,
   никакого — граница жёсткая, как в мастер-промпте; поддержка — только через базу вне продукта.
3. **Видит ли модератор платформы фото PoD покупки на рынке, доставленной продавцом (для споров)?** *По умолчанию:*
   да, только PoD заказов рынка; прямые продажи — нет.
4. **Цена модуля «Transport» и нужен ли лимит машин?** *По умолчанию:* 39 zł за машину в месяц, без лимита, только
   показ до WS-8.
5. **Зона «Dostawa własna» — радиус вокруг депо или вся страна?** *По умолчанию:* радиус (50 км), вне зоны — парк
   платформы.
6. **Демо-партнёр — Mega-Trade или новая фирма?** *По умолчанию:* Mega-Trade с парком в Krakowie (новая фирма
   потребовала бы своих оферов, складов и KYB в сидах).

**Статус (08.12.2026).** Владелец поручил не ждать его решений («Делай все до конца… Не надо постоянно ждать моих
решений»), поэтому все шесть вопросов закрыты значениями по умолчанию выше и реализуются как решения исполнителя.
Владелец может отменить любое из них; дешевле всего отменить 4 и 5 (это настройки), дороже всего — 1 (счета заказа).
