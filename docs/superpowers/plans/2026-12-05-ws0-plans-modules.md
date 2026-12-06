# WS-0 «Тарифы и модули» — план реализации

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** у каждой компании есть план и модули; лимиты и функции проверяет бэкенд; компания ведёт склад без KYB и без BUY/SELL; маркетплейс и его E2E не меняются.

**Architecture:** `users` владеет подпиской (`company_subscriptions`) и публикует в `user-events` событие `CompanyEntitlementsChanged` с уже вычисленными правами. `inventory` и `integration` держат локальную проекцию `company_entitlements` и проверяют по ней; `users` проверяет лимит пользователей по своим данным. Общий контракт (коды, record `Entitlements`, ошибки) — в `platform-commons`. В JWT права не попадают.

**Tech Stack:** Java 25, Spring Boot 4, Flyway, Kafka + outbox (`OutboxWriter`, `IdempotentConsumer`), ShedLock, JUnit 5 + Testcontainers + MockMvc (`TestJwts`), React 19 + TanStack + zustand, vitest, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-05-ws0-plans-modules-design.md` (читать вместе с планом; ссылки вида «§6.5» — на него).

## Global Constraints

- Ветка `feat/ws0-plans-modules` от `dev`. Коммиты только с Mac; push не делать.
- Тяжёлое — только на хосте сборки: `scripts/remote.sh check <svc...>`, `scripts/remote.sh e2e ...`. Локально допустимы тесты одного сервиса: `cd backend/<svc> && ./gradlew test --tests '<Class>'`.
- Модели подагентов: поиск и чтение — `haiku`; реализация и тесты — `sonnet`; сильная модель — только для ревью ветки и задач 2 и 5.
- Планы и лимиты (значения из §5.1): `START` 0 zł, 1 склад, 1 пользователь, 50 документов/мес; `MAGAZYN` 49 zł, 3 склада, 3 пользователя, документы без лимита; `MAGAZYN_PRO` 129 zł, склады без лимита, 10 пользователей, документы без лимита, функции `FORECAST`, `BIN_LOCATIONS`, `API`. «Без лимита» = `null`.
- Модули: `MARKET` (available = true), `TRANSPORT`, `COURIERS`, `DEFERRED_PAYMENT` (available = false).
- Коды ошибок и статусы (§6.6): `PLAN_LIMIT_EXCEEDED` 402, `FEATURE_NOT_IN_PLAN` 402, `MODULE_NOT_ENABLED` 402, `PLAN_DOWNGRADE_BLOCKED` 409, `MODULE_NOT_AVAILABLE` 409. Один код — один статус.
- Ошибки создаются через `new DomainException(CODE, HttpStatus.X, detail)` (или `ConflictException` для 409): `extract_error_codes.py` разбирает именно такие вызовы. Новых классов исключений не заводить.
- ArchUnit: `domain..` не зависит от Spring; контроллеры не используют репозитории; сервис зависит только от своих пакетов и `commons..`; Kafka — только через outbox. Хранилища `archunit_store` не растут; опустевший файл хранилища восстановить из `git HEAD`.
- JaCoCo ≥ 75 % строк и ветвей по каждому новому пакету.
- Realm Keycloak не меняется; новых claim нет.
- Тексты интерфейса — польский основной; ключи добавляются в `frontend/src/locales/{pl,en,ru}` (сборка проверяет полноту).
- `pnpm -s` не использовать; вызывать `corepack pnpm <script>`.

## Review Focus

1. **События прав приходят повторно или не по порядку.** Старое событие не должно затирать новое → проекция сравнивает `version` (задачи 5, 7).
2. **Два одновременных создания на границе лимита** (два склада на `START`, два приглашения) → проходит ровно одно (задачи 4, 5).
3. **Смена месяца** в `Europe/Warsaw`: документ 31-го в 23:59 и 1-го в 00:01 попадают в разные периоды (задача 6).
4. **Деактивированный пользователь** не занимает место; повторная активация на заполненном лимите отклоняется (задача 4).
5. **Нет строки подписки или проекции** → действуют права `START`; `null`-лимит никогда не блокирует (задачи 1, 2, 5).

---

## Файловая карта

| Где | Файлы | Ответственность |
| :-- | :-- | :-- |
| `backend/platform-commons/.../commons/plan/` | `Plan`, `PlanModule`, `PlanFeature`, `PlanLimit`, `Entitlements`, `EntitlementsPayload`, `PlanErrors` | контракт |
| `backend/platform-commons/.../commons/error/DomainException.java`, `web/ProblemDetails.java` | доп. свойства ProblemDetail | |
| `backend/users/.../users/subscription/` | `PlanProperties`, `SubscriptionService`, `SubscriptionDtos`, `SubscriptionController`, `PlanCatalogController`, `EntitlementsPublisher`, `InventoryUsageClient` | подписка |
| `backend/users/.../users/domain/` | `CompanySubscription`, `CompanySubscriptionHistory`, + в `Repositories` | сущности |
| `backend/users/.../db/migration/V13__company_subscriptions.sql`, `db/seed/R__users_demo_seed.sql` | | |
| `backend/inventory/.../inventory/plan/` | `EntitlementsProjection`, `EntitlementsListener`, `PlanUsage`, `PlanUsageController` | проекция, счётчик |
| `backend/inventory/.../db/migration/V12__plan_entitlements.sql`, `db/seed/V911__plan_entitlements_seed.sql` | | |
| `backend/integration/.../integration/plan/` | `EntitlementsProjection`, `EntitlementsListener` | проекция |
| `backend/integration/.../db/migration/V6__plan_entitlements.sql` (+ сид `local`) | | |
| `frontend/src/api/company/` | типы и запросы подписки | |
| `frontend/src/features/company/subscription/`, `frontend/src/routes/company/subscription.tsx` | экран «Plan i moduły» | |
| `frontend/src/components/domain/plan/PlanUpgradeDialog.tsx` | диалог на 402 | |

---

### Task 1: Контракт прав в platform-commons

**Files:**
- Create: `backend/platform-commons/src/main/java/com/marianciuc/nexifly/commons/plan/{Plan,PlanModule,PlanFeature,PlanLimit,Entitlements,EntitlementsPayload,PlanErrors}.java`
- Modify: `.../commons/error/DomainException.java`, `.../commons/web/ProblemDetails.java`
- Test: `backend/platform-commons/src/test/java/com/marianciuc/nexifly/commons/plan/EntitlementsTest.java`, дополнить существующий тест `ProblemDetailAdvice` (найти по имени класса)

**Interfaces — Produces:**

```java
public enum Plan { START, MAGAZYN, MAGAZYN_PRO }
public enum PlanModule { MARKET, TRANSPORT, COURIERS, DEFERRED_PAYMENT }
public enum PlanFeature { FORECAST, BIN_LOCATIONS, API }
public enum PlanLimit { WAREHOUSES, USERS, DOCUMENTS_PER_MONTH }

public record Entitlements(Plan plan, Set<PlanModule> modules, Set<PlanFeature> features,
                           Integer maxWarehouses, Integer maxUsers, Integer maxDocumentsPerMonth) {
    public static Entitlements startDefaults();           // START, {}, {}, 1, 1, 50
    public boolean has(PlanModule m);
    public boolean has(PlanFeature f);
    public Integer max(PlanLimit limit);                   // null = без лимита
    public void requireFeature(PlanFeature f);             // FEATURE_NOT_IN_PLAN
    public void requireModule(PlanModule m);               // MODULE_NOT_ENABLED
    /** Бросает PLAN_LIMIT_EXCEEDED, если max != null и current >= max. current — число ДО создания. */
    public void requireRoom(PlanLimit limit, long current);
}

/** Payload события CompanyEntitlementsChanged v1 (topic user-events, aggregate Company, key companyId). */
public record EntitlementsPayload(UUID companyId, long version, String plan, List<String> modules, List<String> features,
                                  Integer maxWarehouses, Integer maxUsers, Integer maxDocumentsPerMonth) {
    public static final String EVENT_TYPE = "CompanyEntitlementsChanged";
    public static EntitlementsPayload of(UUID companyId, long version, Entitlements e);
    public Entitlements toEntitlements();                  // неизвестные коды модулей/функций пропускаются
}

public final class PlanErrors {
    public static final String PLAN_LIMIT_EXCEEDED = "PLAN_LIMIT_EXCEEDED";
    public static final String FEATURE_NOT_IN_PLAN = "FEATURE_NOT_IN_PLAN";
    public static final String MODULE_NOT_ENABLED = "MODULE_NOT_ENABLED";
    public static final String PLAN_DOWNGRADE_BLOCKED = "PLAN_DOWNGRADE_BLOCKED";
    public static final String MODULE_NOT_AVAILABLE = "MODULE_NOT_AVAILABLE";
    public static DomainException limitExceeded(PlanLimit limit, int max, long current);
    public static DomainException featureNotInPlan(PlanFeature f);
    public static DomainException moduleNotEnabled(PlanModule m);
}
```

`DomainException` получает `Map<String, Object> getProperties()` (по умолчанию пусто) и `DomainException withProperty(String key, Object value)` (возвращает `this`). `ProblemDetails` копирует их в `ProblemDetail.setProperty`. Свойства ошибок: `limitExceeded` → `limit`, `max`, `current`; `featureNotInPlan` → `feature`; `moduleNotEnabled` → `module`.

- [ ] **Step 1: падающие тесты** `EntitlementsTest`:
  - `startDefaults_areOneWarehouseOneUserFiftyDocuments` — `maxWarehouses == 1`, `maxUsers == 1`, `maxDocumentsPerMonth == 50`, `modules` и `features` пусты.
  - `requireRoom_passesBelowMax_throwsAtMax` — `requireRoom(WAREHOUSES, 0)` проходит; `requireRoom(WAREHOUSES, 1)` → `DomainException` с кодом `PLAN_LIMIT_EXCEEDED`, статус 402, свойства `limit=WAREHOUSES`, `max=1`, `current=1`.
  - `requireRoom_nullMaxNeverThrows` — при `maxWarehouses == null` `requireRoom(WAREHOUSES, 1_000_000)` проходит.
  - `requireFeature_and_requireModule_throw402` — коды `FEATURE_NOT_IN_PLAN` / `MODULE_NOT_ENABLED`, статус 402, свойства `feature` / `module`.
  - `payload_roundTrip_ignoresUnknownCodes` — `EntitlementsPayload` с `modules = ["MARKET","FUTURE_X"]` → `toEntitlements().modules() == {MARKET}`.
  - В тесте advice: `DomainException(...).withProperty("limit","USERS")` → в JSON есть `$.limit == "USERS"` и `$.code`.
- [ ] **Step 2:** `cd backend/platform-commons && ./gradlew test --tests '*EntitlementsTest'` → FAIL (классов нет).
- [ ] **Step 3:** реализовать по сигнатурам выше.
- [ ] **Step 4:** `./gradlew test` в `platform-commons` → PASS.
- [ ] **Step 5:** commit `feat(commons): plan entitlements contract and plan error codes`.

---

### Task 2: Подписка в users — модель, конфигурация, событие

**Files:**
- Create: `backend/users/src/main/resources/db/migration/V13__company_subscriptions.sql`
- Create: `.../users/subscription/{PlanProperties,SubscriptionService,EntitlementsPublisher}.java`
- Create: `.../users/domain/{CompanySubscription,CompanySubscriptionHistory}.java`; Modify: `.../users/domain/Repositories.java`
- Modify: `.../users/support/UserEvents.java`, `backend/users/src/main/resources/application.yaml`, `db/seed/R__users_demo_seed.sql`
- Test: `backend/users/src/test/java/com/marianciuc/nexifly/users/subscription/{SubscriptionServiceTest,SubscriptionIT}.java`; дополнить `ScheduledJobsLockTest`

**Interfaces:**
- Consumes: Task 1.
- Produces:

```java
@ConfigurationProperties("nexlify.plans")
public record PlanProperties(Map<Plan, PlanDef> plans, Map<PlanModule, ModuleDef> modules) {
    public record PlanDef(int pricePln, Integer maxWarehouses, Integer maxUsers, Integer maxDocumentsPerMonth,
                          @DefaultValue Set<PlanFeature> features) {}
    public record ModuleDef(@DefaultValue("false") boolean available, String pricing) {}  // pricing: COMMISSION | PER_VEHICLE | PER_LABEL | PARTNER_FEE
}

public class SubscriptionService {
    /** Права компании; нет строки подписки → Entitlements.startDefaults(). */
    public Entitlements entitlements(UUID companyId);
    public boolean marketEnabled(UUID companyId);
    /** Вызывается из CompanyService.register в той же транзакции; пишет строку и событие. */
    public void createFor(Company company, boolean market);
    /** Меняет план/модули, пишет историю и событие. platformOverride = true пропускает проверку понижения. */
    public CompanySubscription change(UUID companyId, Plan plan, Set<PlanModule> modules, boolean platformOverride);
}
```

DDL (`V13`): `company_subscriptions(company_id UUID PK REFERENCES companies, plan VARCHAR(32) NOT NULL, modules VARCHAR(255) NOT NULL DEFAULT '', changed_at TIMESTAMPTZ NOT NULL, changed_by VARCHAR(255), published_version BIGINT NOT NULL DEFAULT 0, version BIGINT NOT NULL DEFAULT 1)`; `company_subscription_history(id UUID PK, company_id, from_plan, to_plan, from_modules, to_modules, changed_at, changed_by)`. Миграция вставляет каждой существующей компании `MAGAZYN_PRO`, `MARKET`, `published_version = 0`. `modules` — CSV через существующий `CsvSetConverter`.

Сид `R__users_demo_seed.sql` (repeatable, идёт после версионных миграций): после вставки компаний — `INSERT ... ON CONFLICT (company_id) DO NOTHING` с `MAGAZYN_PRO` + `MARKET` для всех демо-компаний.

`application.yaml` — блок `nexlify.plans` со значениями из Global Constraints; `MARKET.pricing = COMMISSION`, `TRANSPORT = PER_VEHICLE`, `COURIERS = PER_LABEL`, `DEFERRED_PAYMENT = PARTNER_FEE`.

`UserEvents.entitlementsChanged(UUID companyId, long version, Entitlements e)` — `outbox.write("Company", companyId, TOPIC, EntitlementsPayload.EVENT_TYPE, 1, companyId, EntitlementsPayload.of(...))`.

`EntitlementsPublisher.publishPending()` — `@Scheduled(fixedDelayString = "PT30S")` + `@SchedulerLock(name = "users-entitlements-publish", lockAtMostFor = "PT5M", lockAtLeastFor = "PT5S")`: для строк с `published_version < version` публикует событие и ставит `published_version = version`. Это и есть первичная рассылка для мигрированных компаний. `createFor` и `change` публикуют сразу и сами выставляют `published_version`.

- [ ] **Step 1: падающие тесты.**
  - `SubscriptionServiceTest` (юнит, без Spring): `entitlements_noRow_returnsStartDefaults`; `entitlements_magazynPro_hasThreeFeaturesAndNullWarehouses` (`maxUsers == 10`); `change_unavailableModule_throwsModuleNotAvailable` (`TRANSPORT` → `ConflictException`, код `MODULE_NOT_AVAILABLE`); `change_writesHistoryAndEventWithIncrementedVersion`.
  - `SubscriptionIT` (`@SpringBootTest`, профиль `local`, как `UsersApiIntegrationTest`): `seededCompanies_haveMagazynProAndMarket` (BALTYK `00000000-0000-0000-0000-000000000010`); `publisher_emitsEventForUnpublishedRows_once` — после `publishPending()` в `outbox_events` есть `CompanyEntitlementsChanged` для BALTYK, повторный вызов новых строк не добавляет.
- [ ] **Step 2:** `cd backend/users && ./gradlew test --tests '*SubscriptionServiceTest'` → FAIL.
- [ ] **Step 3:** реализовать. `ScheduledJobsLockTest` должен увидеть новый `@Scheduled` с `@SchedulerLock`.
- [ ] **Step 4:** `./gradlew test --tests '*Subscription*' --tests '*ScheduledJobsLockTest' --tests '*ArchitectureTest'` → PASS.
- [ ] **Step 5:** commit `feat(users): company subscriptions, plan catalogue config, CompanyEntitlementsChanged`.

---

### Task 3: Регистрация «только склад», роли и действующие возможности

**Files:**
- Modify: `.../users/company/dto/CompanyDtos.java` (`RegisterCompanyRequest.capabilities` — убрать `@NotEmpty`, `null` = пусто), `.../users/company/CompanyService.java:91-138`, `.../users/kyb/KybService.java:187-195`, `.../users/support/Role.java:20-21`, `.../users/auth/CompanyCapabilities.java`, вызовы `effective` в `auth/KeycloakSync.java:71,98` и `auth/AuthService.java:163`
- Test: `users/src/test/.../domain/UsersDomainTest.java`, `DomainRulesTest.java`, `UsersApiIntegrationTest.java`, новый `company/WarehouseOnlyRegistrationIT.java`

**Interfaces:**
- Consumes: `SubscriptionService.createFor`, `marketEnabled` (Task 2).
- Produces: `CompanyCapabilities.effective(Company company, boolean marketEnabled)` — при `marketEnabled == false` из результата убираются `BUY` и `SELL`; `PLATFORM` и `CARRY` остаются.

Поведение:
- `register`: BUY больше не добавляется принудительно. Пустой набор допустим. `subscriptions.createFor(c, !caps.isEmpty())`.
- Основатель создаётся с ролями `{COMPANY_ADMIN, WAREHOUSE_SUPERVISOR}`.
- `KybService.submit`: строка `requested.add("BUY")` (≈193) удаляется; если после этого набор пуст — `ValidationException("KYB_CAPABILITIES_INVALID", ...)` (код уже существует, 422): подавать на проверку без запроса BUY/SELL нечего.
- `Role.WAREHOUSE_OPERATOR`, `Role.WAREHOUSE_SUPERVISOR` → `List.of()` (любая компания).
- Изменение модуля `MARKET` в `SubscriptionService.change` должно синхронизировать пользователей компании в Keycloak тем же путём, что `CompanyVerified` (см. `KeycloakSyncListener`), иначе `AuthService.matches` отклонит вход. Вызвать существующий метод синхронизации всех пользователей компании.

- [ ] **Step 1: падающие тесты.**
  - `UsersDomainTest`: `effective_withoutMarket_dropsBuyAndSell_keepsPlatformAndCarry`; `warehouseRoles_allowedForCompanyWithoutCapabilities` (`Role.WAREHOUSE_SUPERVISOR.allowedFor(Set.of()) == true`; `SALES_MANAGER` по-прежнему `false`).
  - `WarehouseOnlyRegistrationIT`: `register_withoutCapabilities_createsStartSubscription_andFounderIsAdminAndSupervisor` — `POST /api/v1/companies/register` с `"capabilities": []` → 2xx; в БД подписка `START`, модули пусты; у пользователя роли `COMPANY_ADMIN` и `WAREHOUSE_SUPERVISOR`; у компании `requestedCapabilities` пусто. `register_withBuy_enablesMarket` — `["BUY"]` → модули `MARKET`, `requestedCapabilities == {BUY}`. `disablingMarket_removesBuySellFromEffective_andReenablingRestores` — на BALTYK.
  - Существующий `UsersApiIntegrationTest.staffSodAndSettingsAndAudit` должен остаться зелёным; если правила SoD запрещают `COMPANY_ADMIN` + `WAREHOUSE_SUPERVISOR` — разрешить именно это сочетание и добавить на него тест.
- [ ] **Step 2:** запустить новые тесты → FAIL.
- [ ] **Step 3:** реализовать.
- [ ] **Step 4:** `cd backend/users && ./gradlew test` → PASS целиком (регистрация и KYB покрыты существующими тестами — они не должны покраснеть).
- [ ] **Step 5:** commit `feat(users): warehouse-only registration, warehouse roles without SELL, MARKET gates BUY/SELL`.

---

### Task 4: Лимит пользователей и API подписки

**Files:**
- Create: `.../users/subscription/{SubscriptionDtos,SubscriptionController,PlanCatalogController,InventoryUsageClient}.java`
- Modify: `.../users/company/EmployeeService.java` (`createInvited` ≈190, `setActive` ≈110), `.../users/domain/Repositories.java` (`AppUserRepository.countByCompanyIdAndStatusIn`), `.../users/admin/PlatformAdminController.java`, `.../users/config/SecurityConfig.java` (публичный `GET /api/v1/plans`), `application.yaml` (`nexlify.users.inventory-url: ${INVENTORY_SERVICE_URL:http://localhost:8083}` + поле в `UsersProperties`)
- Test: `users/src/test/.../subscription/SubscriptionApiIT.java`, `company/UserLimitIT.java`

**Interfaces:**
- Consumes: Tasks 1–3; `GET /api/v1/internal/inventory/plan-usage/{companyId}` из Task 5 (до её готовности — мок клиента).
- Produces (HTTP):
  - `GET /api/v1/plans` (без аутентификации) → `{ plans: [{code, pricePln, maxWarehouses, maxUsers, maxDocumentsPerMonth, features[]}], modules: [{code, available, pricing}] }`
  - `GET /api/v1/companies/me/subscription` (любой пользователь компании) → `{ plan, modules[], features[], maxWarehouses, maxUsers, maxDocumentsPerMonth, usedUsers, changedAt }`
  - `PUT /api/v1/companies/me/subscription` (`COMPANY_ADMIN`) тело `{ plan, modules[] }` → то же представление
  - `PUT /api/v1/platform/companies/{id}/subscription` (`PLATFORM_ADMIN`, как соседние методы `PlatformAdminController`) — без проверки понижения
  - `InventoryUsageClient.warehouses(UUID companyId): int` — `InternalRestClients.forServiceAsSystem(props.inventoryUrl())`; при `RestClientException` бросает `DomainException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, ...)` (код `ErrorCodes.DEPENDENCY_UNAVAILABLE` уже есть).

Правила:
- Занятые места = пользователи компании в статусах `ACTIVE` и `INVITED`. `createInvited` вызывает `entitlements.requireRoom(USERS, used)` — кроме основателя при регистрации (компания ещё пуста, проверка пройдёт сама) и платформенного персонала (`inviteStaff`: платформа на `MAGAZYN_PRO`).
- `setActive(…, true)` для `DEACTIVATED` → та же проверка.
- Гонка: перед подсчётом — `SELECT … FOR UPDATE` строки `company_subscriptions` компании (или `pg_advisory_xact_lock`), чтобы два параллельных приглашения не прошли оба.
- Понижение (`change` без `platformOverride`): если `usedUsers > newMaxUsers` или `warehouses > newMaxWarehouses` → `ConflictException(PLAN_DOWNGRADE_BLOCKED, …)` со свойствами `limit`, `max`, `current`. Число складов запрашивается только когда у нового плана `maxWarehouses != null`.

- [ ] **Step 1: падающие тесты.**
  - `UserLimitIT`: `start_secondInvitation_is402` (новая компания из Task 3: приглашение → 402, `$.code == "PLAN_LIMIT_EXCEEDED"`, `$.limit == "USERS"`, `$.max == 1`, `$.current == 1`); `magazyn_allowsThreeUsers_fourthIs402`; `deactivatedUser_freesSeat_reactivationAtLimitIs402`; `twoParallelInvitations_onlyOnePasses` (два потока, `MAGAZYN` с двумя занятыми местами → ровно один 2xx).
  - `SubscriptionApiIT`: `plans_isPublic_andListsThreePlansWithPrices` (0, 49, 129); `me_returnsPlanAndUsage`; `put_requiresCompanyAdmin` (PURCHASER → 403); `upgrade_emitsEvent`; `downgrade_blockedByUsers_is409`; `downgrade_blockedByWarehouses_is409` (мок клиента возвращает 4, цель `MAGAZYN`); `downgrade_inventoryDown_is503`; `enableTransport_is409_MODULE_NOT_AVAILABLE`; `platformAdmin_canSetAnyPlan`.
- [ ] **Step 2:** запустить → FAIL.
- [ ] **Step 3:** реализовать.
- [ ] **Step 4:** `cd backend/users && ./gradlew test` → PASS.
- [ ] **Step 5:** commit `feat(users): subscription API, user limit, downgrade guard`.

---

### Task 5: Проекция прав в inventory, лимит складов, пауза офферов без MARKET

**Files:**
- Create: `backend/inventory/src/main/resources/db/migration/V12__plan_entitlements.sql`, `db/seed/V911__plan_entitlements_seed.sql`
- Create: `.../inventory/plan/{EntitlementsProjection,EntitlementsListener,PlanUsageController}.java`
- Modify: `.../inventory/stock/WarehouseService.java:63-76`, `.../inventory/catalog/SellerOfferService.java`, `.../inventory/common/Roles.java`
- Test: `inventory/src/test/.../plan/{EntitlementsProjectionIT,WarehouseLimitIT,MarketOffPausesOffersIT}.java`

**Interfaces:**
- Consumes: Task 1.
- Produces:

```java
public class EntitlementsProjection {
    /** Нет строки → Entitlements.startDefaults(). */
    public Entitlements forCompany(UUID companyId);
    /** Блокирует строку компании до конца транзакции (создаёт её со START, если нет) и возвращает права. */
    public Entitlements lockForCompany(UUID companyId);
    /** Применяет событие, только если payload.version() >= сохранённой. Возвращает true, если применено. */
    boolean apply(EntitlementsPayload payload);
}
// SellerOfferService
public int pauseAllForCompany(UUID sellerCompanyId);   // ACTIVE → PAUSED + OfferUpserted, как переход "pause"
```

- HTTP: `GET /api/v1/inventory/plan-usage` (роли `Roles.WAREHOUSE_READ`) → `{ warehouses, maxWarehouses, documentsThisMonth, maxDocumentsPerMonth, period }` (`documentsThisMonth` до Task 6 = 0); `GET /api/v1/internal/inventory/plan-usage/{companyId}` (`Roles.SYSTEM_IMPORT`, т. е. `SYSTEM_INTERNAL`) → `{ warehouses }`.

DDL (`V12`): `company_entitlements(company_id UUID PK, plan VARCHAR(32) NOT NULL, modules VARCHAR(255) NOT NULL DEFAULT '', features VARCHAR(255) NOT NULL DEFAULT '', max_warehouses INT, max_users INT, max_documents_per_month INT, version BIGINT NOT NULL DEFAULT 0, updated_at TIMESTAMPTZ NOT NULL)`; `plan_usage(company_id UUID, period CHAR(7), documents INT NOT NULL DEFAULT 0, PRIMARY KEY (company_id, period))`. Миграция вставляет `MAGAZYN_PRO` + `MARKET` + три функции, лимиты `NULL/10/NULL`, `version = 0` для каждого `DISTINCT owner_company_id` из `warehouses` и каждого `DISTINCT seller_company_id` из `offers` — чтобы существующие компании не упёрлись в `START` до прихода события. Сид `V911` делает то же для демо-компаний (`ON CONFLICT DO NOTHING`): сиды `V900+` идут после `V12`.

`EntitlementsListener` — по образцу `directory/CompanyDirectoryListener` (тот же разбор конверта, `IdempotentConsumer.runOnce`), `groupId = "inventory-entitlements"`, обрабатывает только `CompanyEntitlementsChanged`. После применённого события без `MARKET` вызывает `pauseAllForCompany`.

`WarehouseService.create`: первой строкой `projection.lockForCompany(company).requireRoom(PlanLimit.WAREHOUSES, warehouses.countByOwnerCompanyId(company))`. Считаются все склады компании, включая неактивные.

- [ ] **Step 1: падающие тесты** (наследники `IntegrationTestBase`; слушатели Kafka в ИТ выключены — вызывать `listener.onMessage(json)` напрямую, как `CompanyDirectoryIT`).
  - `EntitlementsProjectionIT`: `unknownCompany_getsStartDefaults`; `event_isAppliedOnce` (тот же `eventId` дважды); `olderVersion_doesNotOverwriteNewer` (v5, затем v3 → остаётся v5); `seededCompanies_areMagazynPro` (AGRO).
  - `WarehouseLimitIT`: `start_secondWarehouse_is402` (новая компания без строки: первый `POST /api/v1/warehouses` → 2xx, второй → 402, `$.limit == "WAREHOUSES"`); `magazyn_fourthWarehouse_is402`; `pro_isUnlimited`; `twoParallelCreates_onStart_onlyOnePasses`; `planUsage_reportsCountsAndLimits`; `internalPlanUsage_requiresSystemIdentity` (обычный пользователь → 403/404, как у соседних системных эндпоинтов).
  - `MarketOffPausesOffersIT`: `eventWithoutMarket_pausesActiveOffers_andEmitsOfferUpserted` (на отдельной тестовой компании-продавце с одним ACTIVE-оффером; в `outbox_events` появляется `OfferUpserted`); `eventWithMarket_doesNotResumePausedOffers`.
- [ ] **Step 2:** запустить → FAIL.
- [ ] **Step 3:** реализовать.
- [ ] **Step 4:** `scripts/remote.sh check inventory` → PASS, ArchUnit-хранилища без изменений (`git status backend/inventory/src/test/resources/archunit_store` пуст).
- [ ] **Step 5:** commit `feat(inventory): entitlements projection, warehouse limit, offers paused without MARKET`.

---

### Task 6: Счётчик и лимит складских документов

**Files:**
- Create: `.../inventory/plan/PlanUsage.java`
- Modify: `.../inventory/documents/StockDocumentService.java:529,653`, `.../inventory/documents/StocktakeService.java:173`, `.../inventory/transfer/TransferService.java:153`, `.../inventory/saga/ReservationService.java:294`, `.../inventory/plan/PlanUsageController.java`
- Test: `inventory/src/test/.../plan/{PlanUsageTest,DocumentLimitIT}.java`

**Interfaces:**
- Consumes: `EntitlementsProjection` (Task 5).
- Produces:

```java
public class PlanUsage {
    /** Проверка лимита и +1 в одной операции; вызывать в транзакции выдачи номера. Бросает PLAN_LIMIT_EXCEEDED. */
    public void countUserDocument(UUID companyId);
    /** +1 без проверки — для документов саги заказа. */
    public void countSystemDocument(UUID companyId);
    public int documentsThisMonth(UUID companyId);
    static String period(Clock clock);   // "YYYY-MM" в NexlifyTime.ZONE
}
```

Точки вызова (все — рядом с выдачей номера, §6.5):

| Место | Вызов |
| :-- | :-- |
| `StockDocumentService.createInitialReceiptDraft` (стр. ≈529) | `countUserDocument` |
| `StockDocumentService.number()` (стр. ≈653) — только ветка, где берётся новый номер | `countUserDocument` |
| `StocktakeService` (стр. ≈173, INW) | `countUserDocument` |
| `TransferService` (стр. ≈153, MM) | `countUserDocument` |
| `ReservationService` (стр. ≈294, WZ саги) | `countSystemDocument` |
| `ContractService` (UM) | не трогать |

`countUserDocument`: `lockForCompany`, затем `INSERT INTO plan_usage … ON CONFLICT … DO UPDATE SET documents = plan_usage.documents + 1 RETURNING documents`; если `max != null` и результат > `max` — бросить `PlanErrors.limitExceeded(DOCUMENTS_PER_MONTH, max, результат − 1)` (транзакция откатит инкремент).

- [ ] **Step 1: падающие тесты.**
  - `PlanUsageTest` (юнит): `period_usesWarsawZone_atMonthBoundary` — `Clock` на `2026-12-31T22:59:00Z` → `"2026-12"`; на `2026-12-31T23:01:00Z` → `"2027-01"`.
  - `DocumentLimitIT` (новая компания на `START`, свой склад и приёмка через существующие API документов): `fiftiethDocumentPasses_fiftyFirstIs402` (`$.limit == "DOCUMENTS_PER_MONTH"`, `$.max == 50`, `$.current == 50`; чтобы не проводить 50 документов, заранее выставить `plan_usage.documents = 49` SQL-ом); `rejectedDocument_doesNotIncrementCounter`; `numberedDraft_countsOnce_postingDoesNotCountAgain`; `sagaDocument_isCountedButNeverBlocked` (счётчик = 50, вызов пути саги проходит, счётчик = 51); `magazyn_isUnlimited`; `planUsage_showsDocumentsThisMonth`.
- [ ] **Step 2:** запустить → FAIL.
- [ ] **Step 3:** реализовать.
- [ ] **Step 4:** `scripts/remote.sh check inventory` → PASS.
- [ ] **Step 5:** commit `feat(inventory): monthly warehouse document counter and plan limit`.

---

### Task 7: Функция API в integration

**Files:**
- Create: `backend/integration/src/main/resources/db/migration/V6__plan_entitlements.sql` (+ сид профиля `local` в существующем каталоге сидов integration)
- Create: `.../integration/plan/{EntitlementsProjection,EntitlementsListener}.java`
- Modify: `.../integration/connection/ConnectionService.java:81`
- Test: `integration/src/test/.../plan/{EntitlementsProjectionTest,ApiFeatureGateTest}.java`

**Interfaces:**
- Consumes: Task 1.
- Produces: `EntitlementsProjection.forCompany(UUID): Entitlements`, `apply(EntitlementsPayload): boolean` — та же семантика, что в Task 5 (таблица `company_entitlements` той же формы; `lockForCompany` и `plan_usage` здесь не нужны). `groupId = "integration-entitlements"`.

`V6` вставляет `MAGAZYN_PRO` + функции для каждого `DISTINCT company_id` из таблицы подключений. Слушатель — по образцу существующего потребителя Kafka в `integration/events` (идемпотентность через `IdempotentConsumer`).

`ConnectionService.create`: первой строкой `projection.forCompany(Actor.companyId()).requireFeature(PlanFeature.API)`. Чтение, отзыв и использование существующих подключений не закрываются.

- [ ] **Step 1: падающие тесты:** `createConnection_withoutApiFeature_is402` (`$.code == "FEATURE_NOT_IN_PLAN"`, `$.feature == "API"`); `createConnection_onPro_passes`; `revokeAndList_workWithoutFeature`; `olderVersion_doesNotOverwriteNewer`; `unknownCompany_getsStartDefaults`. Существующие `ControllersWebTest` и `TenantIsolationWebTest` остаются зелёными (их компании получают строку `MAGAZYN_PRO` в подготовке теста, если она нужна).
- [ ] **Step 2:** запустить → FAIL.
- [ ] **Step 3:** реализовать.
- [ ] **Step 4:** `scripts/remote.sh check integration` → PASS.
- [ ] **Step 5:** commit `feat(integration): API feature gate on connection creation`.

---

### Task 8: Фронтенд — подписка, доступ, регистрация, диалог 402

**Files:**
- Modify: `frontend/src/api/company/{types.ts,queries.ts,index.ts,fixtures.ts}`, `frontend/src/api/http.ts` (`ApiError.extra: Record<string, unknown>` — все поля ProblemDetail, кроме стандартных), `frontend/src/api/query-keys.ts`
- Create: `frontend/src/features/company/subscription/SubscriptionScreen.tsx`, `frontend/src/routes/company/subscription.tsx`, `frontend/src/components/domain/plan/PlanUpgradeDialog.tsx`
- Modify: `frontend/src/workspaces/company/menu.ts`, `frontend/src/lib/access/workspaces.ts` (`warehouse.capabilities: []`), `frontend/src/lib/access/roles.ts:49-50` (`WOP: []`, `WSV: []`), `frontend/src/features/shell/registration/RegistrationWizard.tsx:32,68,216-222`, `frontend/src/api/account/{types.ts,queries.ts:140}`, место создания `QueryClient` (глобальный обработчик ошибок), `frontend/src/locales/{pl,en,ru}/{company,auth,common}.json`
- Test: `frontend/src/lib/access/access.test.ts`, `frontend/src/api/http.test.ts`, `frontend/src/features/company/subscription/SubscriptionScreen.test.tsx`, `frontend/src/api/fixtures.test.tsx`

**Interfaces:**
- Consumes: HTTP из Task 4 и `GET /api/v1/inventory/plan-usage` из Task 5.
- Produces: `useSubscription()`, `usePlanCatalog()`, `usePlanUsage()`, `useChangeSubscription()`; тип `Subscription { plan; modules; features; maxWarehouses; maxUsers; maxDocumentsPerMonth; usedUsers; changedAt }`.

Поведение:
- Экран `/company/subscription` «Plan i moduły»: текущий план; три карточки планов с ценой и лимитами; переключатели модулей (недоступные — выключены, подпись «wkrótce»); три полосы расхода (пользователи, склады, документы за месяц; без лимита — «bez limitu»); строка «Płatności za plan zostaną włączone później». Смена — только `OWN`; остальные видят экран без кнопок.
- Мастер регистрации: `z.enum(['WAREHOUSE','BUY','BUY_SELL'])`, по умолчанию `WAREHOUSE`. Подписи: «Magazyn», «Magazyn i zakupy na rynku», «Magazyn, zakupy i sprzedaż na rynku». Отправка: `WAREHOUSE → []`, `BUY → ['BUY']`, `BUY_SELL → ['BUY','SELL']`.
- `PlanUpgradeDialog`: открывается на `ApiError.status === 402` с кодом `PLAN_LIMIT_EXCEEDED` / `FEATURE_NOT_IN_PLAN` / `MODULE_NOT_ENABLED`. Заголовок «Ta funkcja wymaga wyższego planu»; для лимита — текст с `max`; `OWN` — кнопка «Zmień plan» → `/company/subscription`; остальным — «Poproś administratora firmy o zmianę planu».
- Рыночные разделы отдельно скрывать не нужно: без `MARKET` действующие BUY/SELL пусты, и существующий отбор по возможностям их уже убирает.
- Фикстуры демо-режима: подписка `MAGAZYN_PRO` + `MARKET`.

- [ ] **Step 1: падающие тесты.** `access.test.ts`: `warehouse workspace is available to WSV without capabilities`; `supplier workspace is not available without SELL`. `http.test.ts`: `ApiError keeps extra problem fields (limit, max, current)`. `SubscriptionScreen.test.tsx`: `shows three plans with prices 0, 49, 129`; `unavailable modules are disabled`; `non-admin sees no change buttons`; `unlimited is rendered as "bez limitu"`.
- [ ] **Step 2:** `cd frontend && corepack pnpm test` → новые тесты FAIL.
- [ ] **Step 3:** реализовать в стиле соседних экранов `features/company/*`.
- [ ] **Step 4:** `corepack pnpm test && corepack pnpm typecheck && corepack pnpm lint && corepack pnpm build` → PASS.
- [ ] **Step 5:** наблюдение в реальном рендерере (после Task 9, шаг 2): открыть `localhost:3000/company/subscription` и мастер регистрации, снять скриншоты в `docs/superpowers/w2-screens/ws0-*.png`, исправить увиденное.
- [ ] **Step 6:** commit `feat(frontend): plan and modules screen, warehouse-only registration, plan upgrade dialog`.

---

### Task 9: Контракты, сквозная проверка, документы

**Files:**
- Modify: `docs/contracts/error-codes.md` (генерация), `docs/contracts/events/user-events-kyb.md` (раздел про `CompanyEntitlementsChanged`), `docs/contracts/events/schemas/*` (через `generate_schemas.py`, если схема `user-events` генерируется), `docs/contracts/openapi/{users,inventory,integration}.json`, `docs/contracts/frontend-api-map.md`
- Create: `frontend/e2e/real-backend-e2e11-warehouse-only.spec.ts`
- Vault: заметки 26, 61, 28, 03, 27 (по `CLAUDE.md` vault)

- [ ] **Step 1:** `python3 docs/contracts/scripts/extract_error_codes.py --markdown` → обновить `error-codes.md`; `--check` → OK, пять новых кодов с одним статусом каждый.
- [ ] **Step 2:** `scripts/remote.sh up` → `scripts/remote.sh status` зелёный; `bash docs/contracts/scripts/freeze_openapi.sh` (обновить), затем `--check` → OK; `bash docs/contracts/scripts/check_contracts.sh` → OK.
- [ ] **Step 3:** новый E2E `e2e11`: регистрация «Magazyn» → установка пароля по приглашению (способ получения ссылки — как в существующих спецификациях/`real-backend-helpers.ts`; если помощника нет — токен из таблицы `users.users` через туннель Postgres `:5432`) → вход → в меню нет рыночных разделов → создан первый склад → второй склад даёт диалог плана → экран «Plan i moduły» → смена на `MAGAZYN` → второй склад создаётся.
- [ ] **Step 4:** `scripts/remote.sh check users inventory integration` → PASS; `scripts/remote.sh e2e` (все real-backend спецификации, включая `e2e11`) → PASS. Записать числа тестов и покрытие новых пакетов (JaCoCo-отчёты `subscription`, `plan`) — строки и ветви ≥ 75 %.
- [ ] **Step 5:** vault: строка BL-62 «Тарифы и модули» в заметке 26 §4 с доказательствами (ID тестов, дата прогона E2E), пакет WP-37 в 61, ADR-035 в 28, матрица ролей в 03 (WOP/WSV без SELL; основатель = OWN + WSV), имена `Plan`, `PlanModule`, `PlanFeature`, `Entitlements` в 27; `updated:` во фронтматтере.
- [ ] **Step 6:** commit `docs(contracts): plan error codes, CompanyEntitlementsChanged, frozen OpenAPI; e2e11 warehouse-only`.

---

## Порядок и параллельность

`1 → 2 → 3 → 4` (один сервис `users`, строго по очереди). После Task 1 параллельно с цепочкой users можно вести `5 → 6` (inventory) и `7` (integration). Task 8 — после 4 и 5. Task 9 — последней.

## Что план сознательно не делает

- Оплата и счета за подписку (WS-8), учёт потребления модулей (WS-6, WS-7), рабочие API-ключи (WS-0b).
- Проверка `BIN_LOCATIONS` и `FORECAST`: коды и проекция есть, точки проверки появятся в WS-1 и WS-5.
