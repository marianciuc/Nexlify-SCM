# WS-5 «Аналитика и прогноз» — дизайн

Дата: 08.12.2026. Основа: `dev@07acfe78` (WS-0…WS-4 влиты), ветка `feat/ws5-analytics-forecast`. Мастер-промпт:
`docs/superpowers/specs/2026-12-05-standalone-wms-master-prompt.md`, §5 WS-5 «Источник — и прямые продажи, и рынок.
Скорость продаж, неликвиды и старение запаса, сезонность, прогноз спроса с проверкой на истории (ошибка прогноза
показывается пользователю), подсказки дозаказа (точка заказа = спрос за срок поставки + страховой запас), „заказываем
слишком много / слишком мало“, история закупочных цен и анализ затрат. Заменить заглушку `ForecastScreen`» (пробел G4).
Опирается на WS-0 (тарифы, `PlanFeature.FORECAST`), WS-1 (товар компании без офера), WS-2 (прямые продажи и закупки,
события `DirectSaleIssued` / `DirectPurchaseReceived`).

Владелец распорядился не ждать его решений. Каждое решение помечено **Решение** и принято исполнителем; все они
собраны в §18 и могут быть отменены владельцем. Вопросы, которые может решить только владелец, — в §19, у каждого
указано, что принято по умолчанию.

Сокращения путей: `ANA` = `backend/analytics/src/main/java/com/marianciuc/nexifly/analytics`,
`AMIG` = `backend/analytics/src/main/resources/db`, `INV` = `backend/inventory/src/main/java/com/marianciuc/nexifly/inventory`,
`IMIG` = `backend/inventory/src/main/resources/db`, `FE` = `frontend/src`.

## 1. Зачем

Мастер-промпт (§2) описывает день первого клиента: фирма «видит, что продаётся много, чего заказывается недостаточно,
какая у товара сезонность, и получает прогноз „что и когда пора дозаказать“; анализирует закупочные цены, затраты и
маржу». Сейчас для этого нет ничего: `FE/features/supplier/analytics/ForecastScreen.tsx` — пустая заглушка, ABC/XYZ и
тренд продаж в `analytics` считаются только по заказам маркетплейса, а прямые продажи и закупки WS-2 аналитика
сознательно игнорирует (`DirectTradeEventsIgnoredTest`). В `inventory` есть только ручной `reorder_point` на паре
«товар × склад» и уведомление `StockLevelLow`; срока поставки нет нигде.

После WS-5 фирма открывает группу меню «Analiza» и видит:
- по каждому товару — скорость продаж, прогноз на 12 недель, ошибку прогноза на собственной истории, срок поставки
  поставщика, страховой запас, точку заказа и «сколько заказать сейчас»; одним действием переносит точку заказа в склад
  и создаёт черновики заказов поставщикам;
- неликвиды и возраст запаса (на всех тарифах);
- «закупаем слишком много / слишком мало» с объяснением в цифрах;
- историю закупочных цен по поставщикам, изменение цен, затраты и маржу по товарам (на всех тарифах);
- кто, когда и с какими параметрами пересчитал прогноз, кто менял настройки и точки заказа.

## 2. Цели, не-цели, анти-цели

**Цели**
1. Единый ряд спроса по товару компании из двух источников: прямые продажи (WZ заказов покупателей, WS-2) и заказы
   маркетплейса продавца.
2. Скорость продаж (4, 13, 52 недели), тренд, дата последней продажи.
3. Неликвиды и старение запаса по партиям; превышение запаса («za dużo») и стоимость излишка.
4. Сезонность: месячные индексы и сравнение лет; применяется, только если улучшает прогноз на истории.
5. Прогноз спроса понедельно на 12 недель простыми объяснимыми методами (SES, SES с сезонными индексами, SBA для
   прерывистого спроса), выбор метода по проверке на истории; ошибка прогноза (WAPE, смещение, MASE) и сравнение с
   наивным прогнозом видны пользователю.
6. Подсказки дозаказа: срок поставки из истории «заказ отправлен → первая PZ» с ручной заменой; страховой запас по
   уровню обслуживания; точка заказа = спрос за срок поставки + страховой запас; рекомендованное количество; статусы
   «Zamów teraz», «Wkrótce», «OK», «Za dużo», «Martwy zapas», «Za mało historii».
7. «Kupujemy za dużo / za mało»: сравнение закупок и продаж за 26 недель с покрытием запаса.
8. История закупочных цен (PZ по заказам поставщику), анализ по поставщикам, расходы на закупку по месяцам, маржа
   прямых продаж и маркетплейса по товарам.
9. Тариф: прогноз и дозаказ — только с `FORECAST` (Magazyn Pro), проверка на бэкенде; остальное — на всех тарифах.
10. История «кто, когда, что»: прогоны прогноза, изменения настроек, перенос точки заказа в склад.

**Не-цели (в бэклог, §16)**
- Прогноз по складам (только по компании в целом), перераспределение между складами по прогнозу.
- Коррекция спроса на дни без остатка (цензурированный спрос), промо-эффекты, праздники, погода.
- Методы машинного обучения, Holt-Winters с трендом, ARIMA, иерархическая сверка прогнозов.
- MOQ, кратность упаковки и EOQ в рекомендованном количестве; автоматическое создание или отправка заказов.
- Цены покупок на маркетплейсе (фирма как покупатель), PZ без заказа поставщику, фактуры поставщика по строкам.
- Сроки годности в прогнозе (риск просрочки до продажи).

**Анти-цели**
- Маркетплейсные витрины не меняют поведения: `ProjectionHandler`, `ProfitMartProjector`, ABC/XYZ, профит, скоринг,
  их тесты (включая `DirectTradeEventsIgnoredTest`, `DirectInvoiceEventsIgnoredTest`) и E2E e01–e15 остаются как есть.
- Ни одна цифра на экране не появляется без объяснения, из чего она получена (формула с подставленными числами).
- Прогноз никогда сам не меняет склад: точку заказа и заказы поставщику создаёт только человек.
- Никакой постоянной фоновой нагрузки: пересчёт раз в сутки ночью и по кнопке, без пересчёта на каждое событие.

## 3. На что опирается дизайн (методы)

| Тема | На что опираемся | Что делает система |
| :-- | :-- | :-- |
| Классификация спроса | Syntetos, Boylan, Croston (2005): ADI (средний интервал между ненулевыми продажами) и CV² ненулевых размеров; пороги 1,32 и 0,49 → smooth, erratic, intermittent, lumpy | §5.4 |
| Простое экспоненциальное сглаживание (SES) | Brown; Hyndman & Athanasopoulos, *Forecasting: Principles and Practice*, гл. 8 | §5.5 |
| Прерывистый спрос | Croston (1972) с поправкой Syntetos–Boylan (SBA): прогноз = (1 − α/2)·z/p | §5.5 |
| Сезонность | Классические мультипликативные индексы по месяцам (декомпозиция) | §5.6 |
| Проверка на истории | Rolling-origin evaluation (Tashman 2000): прогноз на шаг вперёд из каждой точки, параметры только по прошлому | §5.7 |
| Метрика ошибки | WAPE = Σ\|A−F\| / ΣA (устойчива к нулям в отдельных неделях, понятна как %); MASE (Hyndman & Koehler 2006) для диплома; смещение Σ(F−A)/ΣA | §5.7 |
| Страховой запас | SS = z·√(L·σ_e² + d²·σ_L²) — спрос и срок поставки случайны (Silver, Pyke, Peterson) | §5.9 |
| Точка заказа | ROP = спрос за срок поставки + SS (формулировка мастер-промпта) | §5.9 |
| Политика пополнения | (s, S) с периодом просмотра: S = ROP + спрос за период просмотра R | §5.9 |

## 4. Что есть в коде и что из этого следует

Проверено чтением кода 08.12.2026 (подробности — разведка WS-5).

- **analytics — чистая read-модель на событиях.** Порт 8087, схема `analytics`, Flyway `V1…V4`, сиды `R__*.sql`
  (профиль `local`). Источник — только Kafka: `ANA/projection/AnalyticsEventListener` (группа
  `analytics-projections`, `IdempotentConsumer` по `eventId`) → `ProjectionHandler.apply` (switch по `eventType`,
  неизвестные → `false`). Вторая группа `analytics-profit-marts` (`ANA/profit/ProfitMartListener`) — прецедент:
  «своя группа, первый старт перечитывает удерживаемые топики». Единственное задание — `RiskScoreService`
  (cron 03:00 Europe/Warsaw, ShedLock `analytics-risk-scores`), `ScheduledJobsLockTest` требует `@SchedulerLock`.
- **Прямые продажи и закупки игнорируются.** `ProjectionHandler` не знает `DirectSaleIssued`/`DirectPurchaseReceived`,
  тест `DirectTradeEventsIgnoredTest` это фиксирует. События пишет `INV/trade/TradeEvents` (топик `inventory-events`,
  outbox): `DirectSaleIssued` — `salesOrderId`, `salesOrderNumber`, `counterpartyId`, `companyId`, `warehouseId`,
  `documentId`, `documentNumber`, `reversal`, `postedAt`, `lines[productId, quantity, revenueNet, costNet]`;
  `DirectPurchaseReceived` — то же с `purchaseOrderId`, `purchaseOrderNumber` и `lines[productId, quantity, amountNet]`.
  Сторно — второе событие того же `documentId` с `reversal = true`, отрицательными количествами и `postedAt` = момент
  отмены. Названий контрагента и дат заказа поставщику в событиях нет.
- **Срока поставки нет нигде.** `purchase_orders` (`IMIG/migration/V27`) имеет `order_date`, `expected_date`,
  `sent_at`; PZ по заказу несёт `postedAt`. `offers.lead_time_days` — срок отгрузки продавца на маркетплейсе, не срок
  поставщика. Вывод: срок поставки выводится из «заказ отправлен → первая PZ» (§5.8).
- **Идентичность товара.** `IMIG/migration/V13__products.sql`: `products.id` = id офера, если офер есть. Строки
  `OrderSubmitted` идентифицируются `offerId` (`docs/contracts/events/order-events.md`, редакция 2), значит
  `order_line_facts.offer_id` = id товара компании в `inventory`. Демо-сид маркетплейса аналитики
  (`AMIG/seed/R__analytics_demo_seed.sql`) использует строки вида `off-agro-jablka-15`, которых нет в `inventory`.
- **Остатков, партий и заказов в пути аналитика не знает.** `stock_facts` — журнал отдельных событий маркетплейса,
  восстановить из него остаток нельзя (открытие из CSV, INW, MM, отзыв). `inventory` знает всё: `batches`
  (`received_at`, остаток, себестоимость), `batch_movements`, `stock_levels` (`reorder_point`, `max_level`,
  `reorder_qty` на «товар × склад»), открытые строки заказов поставщику (`base_quantity − received_base`).
- **Межсервисный HTTP есть как шаблон.** `commons/http/InternalRestClients` (`forServiceAsSystem` — токен
  `nexlify-internal`, ADR-005), внутренние эндпоинты под `/api/v1/internal/inventory/...` с ролью `SYSTEM_INTERNAL`
  (`INV/plan/PlanUsageController`). У analytics клиентов пока нет; `NEXLIFY_INTERNAL_CLIENT_SECRET` в dev выставляет
  `backend/scripts/dev-up.sh` для всех сервисов, в k8s у `analytics` переменной нет.
- **Тарифы.** `commons/plan/PlanFeature.FORECAST` входит только в `MAGAZYN_PRO`; `Entitlements.requireFeature` бросает
  `FEATURE_NOT_IN_PLAN` (402). Проекция `company_entitlements` из `CompanyEntitlementsChanged` (`user-events`) есть в
  `inventory` и `integration` (`INV/plan/EntitlementsProjection`, `IMIG/migration/V12`), в analytics — нет.
- **История изменений точки заказа отсутствует.** `stock_levels` не хранит автора и времени; PUT-эндпоинты
  `INV/stock/StockLevelController` правят строку на месте.
- **Архитектура analytics** (`ArchitectureTest`): нет зависимостей на классы других сервисов, нет `KafkaTemplate`/
  producer, замороженные правила (домен без Spring, контроллеры без репозиториев, срезы `analytics.(*)..` без циклов,
  без field injection). JaCoCo-ворота считают только пакеты `*.domain*`, `*.service*` (≥ 75 % строк и ветвей).
- **Фронтенд.** Заглушка SCR-225 `/supplier/inventory/forecast` в пространстве «Sprzedaż» (`FE/lib/access/workspaces.ts`,
  `SELLER_INVENTORY_PATHS`), вкладка в `ReportsNav`. Фирма «только склад» пространства продавца не видит — заглушка ей
  недоступна. Прецедент групп меню в обоих пространствах — `FE/workspaces/trade-menu.ts`, `finance-menu.ts` (WS-2, WS-4).
  Гейт функций — `useHasFeature` (`FE/api/company/queries.ts`), диалог апгрейда — `PlanUpgradeDialog`.
- **Миграции.** analytics: следующая `V5`; inventory: последняя `V29__sales_order_advances.sql`, следующая `V30`,
  последний сид `V916__seed_settlements.sql`, следующий `V917`.

## 5. Решения

### 5.1 Где это живёт

**Решение.** Вычисления — в `analytics`, новый срез `ANA/forecast` и маленький срез `ANA/plan`; `inventory` получает
только то, что знает лучше всех: снимок остатков для пополнения, дополнительные поля событий и историю точек заказа.

- `ANA/plan` — `EntitlementsProjection` (копия схемы `inventory`), без зависимостей на `forecast`.
- `ANA/forecast/domain` — чистая математика без Spring: недельный ряд, классификация, SES, SBA, сезонные индексы,
  проверка на истории, выбор метода, срок поставки, страховой запас, статусы. Покрыта JaCoCo (`*.domain*`).
- `ANA/forecast/service` — прогоны, ночное задание, настройки, аудит, скорость, здоровье запаса, цены (JaCoCo).
- `ANA/forecast/ingest` — слушатель группы `analytics-demand` и проектор прямых событий.
- `ANA/forecast/inventory` — HTTP-клиент снимка `inventory` (свой DTO, без импорта классов `inventory`).
- `ANA/forecast/query` — JDBC-доступ (`ForecastDao`), `ANA/forecast/web` — контроллеры и DTO.

Направления: `forecast → plan, projection (только помощник Json), commons`; `plan`, `projection`, `service`, `web` не
импортируют `forecast`. Хранилище ArchUnit не растёт.

Почему не в `inventory`: спрос маркетплейса и его история уже в `analytics`; прогноз — чтение и расчёт, не учётная
операция; `inventory` уже самый большой сервис. Почему не новый сервис: образ, маршрут, CI и k8s ради чтения, которое
`analytics` и так делает; мастер-промпт разрешает новый сервис только при явной необходимости.

### 5.2 Приём прямых событий

**Решение: отдельная группа потребителя `analytics-demand`** (`nexlify.analytics.demand.topics =
inventory-events,user-events`, свой `@KafkaListener`, тот же `IdempotentConsumer` с именем группы). Она принимает
`DirectSaleIssued`, `DirectPurchaseReceived` и `CompanyEntitlementsChanged`; всё остальное — `false`.
`ProjectionHandler` группы `analytics-projections` по-прежнему игнорирует прямые события, поэтому
`DirectTradeEventsIgnoredTest` остаётся верным без правок (в нём меняется только комментарий со ссылкой на новую
группу). Причины: маркетплейсные витрины не трогаем; новая группа при первом старте перечитывает удерживаемые топики
(`auto-offset-reset: earliest`) — это и есть догрузка событий WS-2 и WS-0, уже записанных до выхода WS-5 (прецедент
`analytics-profit-marts`). Ограничение: события старше срока хранения брокера не вернутся — WS-2 и WS-0 вышли
05–06.12, промышленной эксплуатации нет; план проверяет `retention.ms` стенда (по умолчанию брокера — 7 дней).

**Сторно.** Строка хранится по ключу (`document_id`, `product_id`); событие с `reversal = true` не добавляет
отрицательную строку, а ставит `reversed_at` = его `postedAt` на исходной. Спрос считается по живым строкам на дату
проведения. Так отмена WZ не переносит «минус» в неделю отмены. Если сторно пришло раньше исходного события (порядок
внутри ключа `documentId` гарантирован, но защищаемся), создаётся строка-заготовка с `reversed_at` и без количеств,
которую исходное событие заполняет, не снимая `reversed_at`.

**Решение: дополнительные поля событий (версия остаётся 1, поля аддитивны).** В `INV/trade/TradeEvents`:
- оба события: `counterpartyName` (снимок `cp_name` заказа);
- `DirectPurchaseReceived`: `purchaseOrderDate` (`order_date`), `purchaseOrderSentAt` (`sent_at`, может быть `null`),
  `expectedDate`.
Без них аналитике пришлось бы ходить в `inventory` за каждым заказом. `docs/contracts/events/inventory-events.md`
обновляется, «Consumers: analytics (WS-5)».

### 5.3 Ряд спроса и идентичность товара

**Решение: ключ товара — `product_id` (UUID товара компании в `inventory`).** Источники спроса:

| Канал | Откуда | Дата | Количество | Исключается |
| :-- | :-- | :-- | :-- | :-- |
| `DIRECT` | `direct_sale_lines` | `posted_at` WZ | `quantity` (базовые единицы) | `reversed_at IS NOT NULL` |
| `MARKET` | `order_line_facts` ⋈ `order_facts` с `seller_company_id` = фирма, `offer_id` = `product_id::text` | `submitted_at` | `quantity` | `status IN ('CANCELLED','REJECTED')` или `cancelled_at IS NOT NULL`; `offer_id`, не являющийся UUID |

Спрос маркетплейса берётся на дату заказа (это момент спроса), а не отгрузки. Единица офера совпадает с базовой
единицей товара (`V13` создала товар из офера); товары с иной единицей — бэклог. Возвраты по корректировкам WS-3 спрос
не уменьшают (движения товара нет). В прогноз попадают только товары, которые есть в последнем снимке `inventory`
(§5.10) — строки демо-сида маркетплейса с несуществующими id в прогноз не попадают.

**Неделя.** Ведро — ISO-неделя с понедельника по Europe/Warsaw (`NexlifyTime.ZONE`): дата события переводится в
местную дату, затем в понедельник недели. Текущая неполная неделя в подбор и проверку не входит (иначе «падение
спроса» каждый понедельник). Глубина ряда — до 156 недель; начало ряда — неделя первой продажи товара (раньше товара не
было). Недели без продаж внутри ряда — нули.

### 5.4 Классификация спроса

**Решение.** По последним 52 полным неделям (или всему ряду, если короче): ADI = число недель ряда / число ненулевых
недель; CV² = (σ/μ)² ненулевых недельных значений (σ — выборочная, при одной ненулевой неделе CV² = 0).
`SMOOTH` (ADI ≤ 1,32, CV² ≤ 0,49), `ERRATIC` (ADI ≤ 1,32, CV² > 0,49), `INTERMITTENT` (ADI > 1,32, CV² ≤ 0,49),
`LUMPY` (ADI > 1,32, CV² > 0,49). Класс показывается пользователю («Popyt regularny / nieregularny / sporadyczny /
sporadyczny i nieregularny») и определяет набор методов-кандидатов.

Особые состояния (прогноз не строится):
- `NO_HISTORY` — меньше 8 полных недель от первой продажи;
- `NO_DEMAND` — ни одной продажи за 26 недель (товар уходит в «martwy zapas», если есть остаток);
- `EXCLUDED` — пользователь исключил товар из прогноза (§5.12).

### 5.5 Методы прогноза

Все методы детерминированы: без случайности, фиксированные сетки параметров, при равенстве выбирается более простой
метод и меньшее α. Математика — `double` (в Java 17+ строгая и воспроизводимая), на выходе округление до 0,01
`HALF_UP`.

| Код | Метод | Когда кандидат | Формула |
| :-- | :-- | :-- | :-- |
| `MA4` | Średnia z 4 tygodni | всегда (эталон для сравнения, может победить) | F = среднее последних 4 недель |
| `SES` | Wygładzanie wykładnicze | `SMOOTH`, `ERRATIC` | ℓ₁ = y₁; ℓₜ = ℓₜ₋₁ + α(yₜ − ℓₜ₋₁); F = ℓ |
| `SES_SEASONAL` | Wygładzanie wykładnicze z sezonowością | `SMOOTH`, `ERRATIC` и ряд ≥ 104 недель | SES на ряде yₜ / Iₘ₍ₜ₎, прогноз недели w = ℓ · Iₘ₍w₎ (§5.6) |
| `SBA` | Croston–SBA | `INTERMITTENT`, `LUMPY` | по ненулевым неделям: z ← z + α(y − z), p ← p + α(q − p); F = (1 − α/2)·z/p |

- α для `SES`/`SES_SEASONAL` выбирается из сетки {0,1; 0,2; 0,3; 0,5} по минимуму суммы квадратов ошибок прогноза на
  шаг вперёд **на данных до точки прогноза**. Для `SBA` α = 0,1 (типичное значение литературы, подбирать на редких
  данных бессмысленно); инициализация: z = первая ненулевая продажа, p = номер её недели от начала ряда (интервал до
  первой продажи), q — интервал от предыдущей ненулевой недели.
- Прогноз на 12 недель: у `SES`, `MA4`, `SBA` — плоский; у `SES_SEASONAL` — по месяцу каждой будущей недели (месяц
  недели — по её четвергу, как у ISO).
- Интервал 80 %: F ± 1,2816·σ_e·√h (h — номер недели вперёд, σ_e — §5.7), нижняя граница не ниже 0. Подпись на
  графике: «Przedział 80 %».

### 5.6 Сезонность

**Решение.** Месячные мультипликативные индексы по полным годам ряда (нужно ≥ 104 недель):
Iₘ = (средний недельный спрос в неделях месяца m) / (средний недельный спрос за те же годы), затем нормировка, чтобы
среднее двенадцати индексов было 1. Неделя относится к месяцу своего четверга. Неделя с Iₘ < 0,05 при
десезонализации пропускается (деление на почти ноль), её прогноз = 0 («poza sezonem»).

Сезонность **применяется, только если `SES_SEASONAL` выиграл проверку на истории** (§5.7). На экране всегда видны
индексы (столбцы по месяцам) и наложение лет; подпись: «Sezonowość: wyraźna» (сезонная модель выиграла и
max Iₘ / min Iₘ ≥ 1,5), «słaba» (выиграла, отношение меньше), «nie wykryto» (не выиграла или < 104 недель:
«za krótka historia, potrzeba 2 lat»).

### 5.7 Проверка на истории и выбор метода

**Решение: rolling origin, прогноз на шаг вперёд.** Окно проверки — последние k = min(13, n − 8) полных недель (n —
длина ряда), нужно k ≥ 4, иначе ошибка не показывается («za mało danych do oceny»). Для каждой недели окна каждый
кандидат строится только по данным до неё (с подбором α), прогнозирует эту неделю; ошибки копятся.

Метрики выбранного метода (и всех кандидатов — в подробностях):
- **WAPE** = Σ|Aₜ − Fₜ| / ΣAₜ по окну — главная, «Błąd prognozy 18 %». При ΣA = 0 — не определена, причина
  `NO_DEMAND_IN_BACKTEST`.
- **Смещение** = Σ(Fₜ − Aₜ) / ΣAₜ — «prognoza zawyża / zaniża o 4 %».
- **MASE** = среднее |Aₜ − Fₜ| / среднее |yₜ − yₜ₋₁| по неделям до окна; при нулевом знаменателе — не определена.
  Показывается в подробностях и нужна диплому (сравнима между товарами, не ломается на нулях).
- **σ_e** = √(среднее (Aₜ − Fₜ)²) — RMSE ошибок на шаг вперёд, идёт в страховой запас.

**Выбор**: минимальная WAPE среди кандидатов; при равенстве до 0,5 п. п. — порядок `MA4` < `SES` < `SBA` <
`SES_SEASONAL` (проще — лучше). Если WAPE не определена ни у кого — `MA4`. Итоговый метод переобучается на всём ряде.
Пользователь видит метод, его ошибку, ошибку `MA4` («o 9 p.p. lepiej niż średnia z 4 tygodni») и график «prognoza vs
sprzedaż» по окну. Оценка ошибки слегка оптимистична (выбор среди ≤ 4 кандидатов на том же окне) — это оговорено в
подсказке и будет оговорено в дипломе.

Оценка качества: WAPE ≤ 20 % — «dobra», 20–50 % — «umiarkowana», > 50 % — «niska: traktuj jako orientację»
(константы в коде, не в настройках).

### 5.8 Срок поставки

**Решение: из истории, с ручной заменой.** Наблюдение = (дата первой живой PZ заказа поставщику по Warsaw) −
(дата отправки `purchaseOrderSentAt`, если `null` — `purchaseOrderDate`), в днях, только по заказам с PZ за последние
365 дней; учитывается первая живая PZ каждого заказа (последующие частичные приёмки — допоставка, не срок); если первая
PZ сторнирована — берётся следующая живая. Отрицательные наблюдения (PZ раньше отправки — ошибка ввода) отбрасываются.

Источник срока для товара, по порядку:
1. `OVERRIDE` — ручное значение для товара (§5.12);
2. `OBSERVED_PRODUCT` — ≥ 3 наблюдений пары «последний поставщик × товар» (последние 10);
3. `OBSERVED_SUPPLIER` — ≥ 3 наблюдений последнего поставщика по любым товарам (последние 10);
4. `DEFAULT` — настройка компании «domyślny czas dostawy» (14 дней).

«Последний поставщик» — поставщик последней живой PZ товара по заказу. L = среднее наблюдений (дни),
σ_L = выборочное стандартное отклонение (при < 3 наблюдениях или источнике `OVERRIDE`/`DEFAULT` — 0). На карточке
товара — таблица наблюдений: заказ `ZZ/…`, поставщик, отправлен, первая PZ `PZ/…`, дней.

### 5.9 Страховой запас, точка заказа, рекомендация

**Решение.** Все величины — по компании в целом (все склады), в базовых единицах; d — средний недельный прогноз на
горизонте срока поставки, L и σ_L — в неделях (дни / 7).

- **Спрос за срок поставки** DLT = Σ прогноза по неделям 1…⌈L⌉, последняя неделя — с долей L − ⌊L⌋ (для плоского
  прогноза DLT = d·L).
- **Страховой запас** SS = z · √(L·σ_e² + d²·σ_L²), z по уровню обслуживания (настройка компании, по умолчанию 95 %):
  90 % → 1,2816; 95 % → 1,6449; 97,5 % → 1,9600; 99 % → 2,3263 (таблица в коде, других значений нет). Если σ_e не
  определена (нет проверки), σ_e = стандартное отклонение недельных продаж ряда.
- **Точка заказа** ROP = ⌈DLT + SS⌉.
- **Уровень пополнения** S = ⌈DLT + SS + спрос за период просмотра R⌉, R — настройка «jak często zamawiasz»
  (по умолчанию 2 недели).
- **Позиция запаса** = доступно (`available` снимка) + в пути (`onOrder`, открытые строки заказов поставщику).
- **Рекомендованное количество** = max(0, S − позиция), округление вверх до целого. `reorder_qty` склада показывается
  рядом как справка, MOQ и кратность — бэклог.

**Статус товара** (первое сработавшее):

| Статус | Условие | Текст |
| :-- | :-- | :-- |
| `EXCLUDED` | исключён пользователем | Wyłączony z prognozy |
| `NO_HISTORY` | < 8 недель истории | Za mało historii |
| `DEAD` | доступно > 0 и нет продаж `deadStockDays` дней (по умолчанию 90) | Martwy zapas |
| `ORDER_NOW` | позиция ≤ ROP | Zamów teraz |
| `ORDER_SOON` | позиция ≤ ROP + прогноз следующей недели | Wkrótce |
| `OVERSTOCK` | доступно > прогноз на (L + R + `overstockWeeks`) недель, `overstockWeeks` по умолчанию 12 | Za dużo |
| `OK` | иначе | OK |

Излишек для `OVERSTOCK` = доступно − ⌈прогноз на (L + R + overstockWeeks)⌉, его стоимость — по средней себестоимости
снимка. Покрытие запаса (недели) = доступно / d (при d = 0 — «∞»).

Сравнение с текущей настройкой склада: «ROP w magazynie: 40 (suma po magazynach) — zalecany: 88».

### 5.10 Остатки: снимок из inventory

**Решение: analytics не восстанавливает остатки из событий, а читает снимок.** Новый внутренний эндпоинт `inventory`
`GET /api/v1/internal/inventory/companies/{companyId}/replenishment-snapshot` (роль `SYSTEM_INTERNAL`, §7.6) отдаёт
по каждому товару компании (активные; архивные — только с остатком): идентичность (sku, название, единица, группа,
статус), остаток, резерв, блокировки, доступно, в пути, стоимость запаса по себестоимости партий, возрастные корзины
партий (0–30, 31–90, 91–180, 181–365, > 365 дней от `received_at`: количество и стоимость), дату последнего прихода и
последнего расхода, точки заказа по складам (`reorderPoint`, `maxLevel`, `reorderQty`), последнего поставщика
(`LastPurchasePrice`). Один SQL-запрос на блок, без N+1.

analytics вызывает его клиентом `forServiceAsSystem` с `companyId` из своего контекста (из `TenantContext` при запросе
пользователя или из списка компаний в задании) — пользователь не может подставить чужой id. Ответ снимка
сохраняется: `product_dim` (имена, upsert) и `stock_snapshots` (одна строка на товар и дату, перезапись в тот же день) —
это история остатков для будущих графиков и «дней без товара». Недоступен `inventory` → 503
`DEPENDENCY_UNAVAILABLE` для экранов и `FAILED` для прогона.

Почему не события: остаток меняют десятки путей (§4), а снимок даёт и возраст партий, который в событиях отсутствует.
Почему HTTP допустим: `ArchitectureTest` запрещает импорт классов чужих сервисов и producer, но не HTTP; ответ
описан своим DTO в `ANA/forecast/inventory`. k8s: в `k8s/base/apps/analytics/deployment.yaml` добавляются
`NEXLIFY_INTERNAL_CLIENT_SECRET` (из того же секрета, что у `billing`) и `NEXLIFY_ANALYTICS_INVENTORY_URL`.

### 5.11 Когда считается

**Решение: ночью и по кнопке, не по событиям.**
- Задание `ForecastJob`: `@Scheduled(cron = "${nexlify.analytics.forecast.cron:0 30 3 * * *}", zone =
  "Europe/Warsaw")`, `@SchedulerLock(name = "analytics-forecast", lockAtMostFor = "PT30M")`. Компании — с `FORECAST`
  в `company_entitlements` и хотя бы одной продажей или PZ за 400 дней; по одной, каждая в своей транзакции, сбой одной
  не останавливает остальных. Свойство `nexlify.analytics.forecast.enabled` (по умолчанию `true`) позволяет выключить.
  03:30 — после скоринга 03:00, когда хост сборки (рабочий стол владельца) свободен.
- Кнопка «Przelicz teraz» (`POST /forecast/runs`): синхронно для своей компании, не чаще раза в 10 минут
  (`FORECAST_RUN_TOO_SOON`, 409, в ответе `nextAllowedAt`). Сохранение настроек компании запускает полный пересчёт
  (тоже с ограничением); изменение настроек товара пересчитывает только этот товар (прогон с `scope = PRODUCT`, без
  ограничения).
- Объём: товар — ≤ 4 кандидата × ≤ 13 точек × ≤ 156 недель, миллисекунды; фирма с 2 000 товарами — секунды.
- Хранение: прогоны и результаты старше 400 дней удаляет то же задание; `stock_snapshots` — 2 года.

Экран всегда показывает «Przeliczono: 08.12.2026 03:30 (automatycznie)» или «… przez anna@firma.pl». Если прогонов
ещё не было — пустое состояние с кнопкой «Przelicz teraz».

### 5.12 Настройки

**Решение.** Компания (`forecast_settings`, одна строка, версия для оптимистической блокировки): уровень
обслуживания (90 / 95 / 97,5 / 99 %), период просмотра R (1–8 недель), порог излишка `overstockWeeks` (4–52),
порог неликвида `deadStockDays` (30–365), срок поставки по умолчанию (1–180 дней). Товар (`forecast_product_settings`):
ручной срок поставки (1–180 или пусто), «nie prognozuj» (исключить), заметка. Нет строки — значения по умолчанию.
Уровень обслуживания по классу ABC — бэклог.

### 5.13 «Kupujemy za dużo / za mało»

**Решение: два объяснимых показателя по товару**, без отдельной модели.
1. **Состояние сейчас** — статусы `ORDER_NOW`/`ORDER_SOON` («za mało») и `OVERSTOCK` («za dużo») из §5.9.
2. **Поведение закупок за 26 недель** — K = закуплено (живые PZ по заказам) / продано (оба канала).
   «Kupujemy za dużo», если K > 1,25 и покрытие запаса > L + R + overstockWeeks; «Kupujemy za mało», если K < 0,8 и
   статус `ORDER_NOW` или в `stock_snapshots` за 26 недель есть дни с доступным = 0; иначе «Zakupy zgodne ze
   sprzedażą». При продано = 0 и закуплено > 0 — «za dużo», при обоих 0 — не показывается.
Текст всегда с числами: «Kupiono 900 szt., sprzedano 600 szt. (×1,50); zapas na 31 tyg., potrzeba 18».

### 5.14 Неликвиды и старение (все тарифы)

**Решение.** Экран «Rotacja i wiekowanie» строится из живого снимка (§5.10) и рядов спроса, без прогноза:
- корзины возраста по партиям: количество и стоимость, итог по фирме;
- по товару: доступно, стоимость, скорость 4/13/52 недели, тренд (v4 / v13 − 1), последняя продажа, дней без продаж,
  покрытие по скорости 13 недель;
- статус: `DEAD` (§5.9), `SLOW` (покрытие по v13 > 26 недель), `NEW` (первый приход < 30 дней), `ACTIVE`.
Порог `deadStockDays` — из настроек компании или параметр запроса (без `FORECAST` — 90).

### 5.15 Закупочные цены и затраты (все тарифы)

**Решение: источник — строки PZ по заказам поставщику** (`direct_purchase_lines` из `DirectPurchaseReceived`).
Фактуры поставщика WS-4 — без строк, цена по товару из них не получается. PZ без заказа (в том числе открытие
остатков) в историю цен не входят — бэклог.

- Цена строки = `amount_net / quantity` (`NUMERIC(15,4)`), «cena zakupu netto z PZ, bez kosztów dodatkowych (PZK)».
- По товару за период (по умолчанию 90 дней против предыдущих 90): последняя цена и поставщик, средневзвешенная, мин.,
  макс., изменение в %, число поставок; по поставщикам — средняя цена, последняя, число поставок, средний срок поставки
  («najtańszy dostawca» — минимальная средневзвешенная за 365 дней при ≥ 2 поставках).
- По фирме: расходы на закупку по месяцам и поставщикам; «największe podwyżki» — топ изменения цены.
- **Затраты и маржа**: выручка, себестоимость, маржа и % по товару за период: прямые — `revenue_net`, `cost_net`
  строк WZ (строки с `cost_net = null` в маржу не входят, их число показывается); маркетплейс — `line_net` и `cogs_net`
  строк заказов. Каналы показаны раздельно и суммой.

### 5.16 Тарифы и права

**Решение: что требует `FORECAST`.** Прогноз, проверка на истории, сезонность, точки заказа и рекомендации, «za
dużo/za mało», прогоны и настройки прогноза. **На всех тарифах**: скорость продаж, неликвиды и старение, цены и затраты.
Причина: базовая аналитика — часть «удобного складского учёта» (§1 мастер-промпта) и витрина для апгрейда; прогноз —
отличительная функция Magazyn Pro (схема WS-0).

Проверка на бэкенде: каждый метод с прогнозом начинает с `entitlements.forCompany(companyId).requireFeature(FORECAST)`
→ 402 `FEATURE_NOT_IN_PLAN` (`properties.feature = FORECAST`). Проекция: таблица `company_entitlements` в analytics,
события `CompanyEntitlementsChanged` применяются при `version` ≥ сохранённой. Нет строки → START. `V5` заполняет строки
`MAGAZYN_PRO`, `version = 0` для всех компаний из `company_dim` с `SELL` (как `IMIG/migration/V12` — существующие
фирмы на Pro по `users` V13); первое настоящее событие заменяет строку. Ночное задание выбирает компании по той же
таблице.

**Роли** (`ANA/forecast/web/ForecastRoles`, `hasAnyRole`):

| Набор | Роли | Что даёт |
| :-- | :-- | :-- |
| `READ` | COMPANY_ADMIN, WAREHOUSE_SUPERVISOR, SALES_MANAGER, COMPANY_FINANCE, PURCHASER | все экраны и CSV |
| `MANAGE` | COMPANY_ADMIN, WAREHOUSE_SUPERVISOR, PURCHASER | «Przelicz teraz», настройки компании и товара |

`WAREHOUSE_OPERATOR` не получает ничего (он не видит цен, WS-2). Перенос точки заказа и черновики заказов — права
`inventory` на эти действия (кнопки скрыты без них).

### 5.17 История «кто, когда, что»

**Решение.**
- `forecast_runs`: каждый прогон — время начала/конца, `trigger` (`NIGHTLY`, `MANUAL`, `SETTINGS`, `PRODUCT`), автор
  (`requested_by_id`, `requested_by_email`; задание — `system`), настройки на момент прогона (JSONB), число товаров,
  статус и ошибка. Результаты прогонов хранятся (`forecast_results` на прогон × товар), поэтому карточка товара
  показывает «Historia przeliczeń»: дата, кто/как, метод, прогноз в неделю, ROP, WAPE — видно, как менялась рекомендация.
- `forecast_audit` (только добавление): `SETTINGS_UPDATED` и `PRODUCT_SETTINGS_UPDATED` с «до/после», `RUN_REQUESTED`.
- `inventory`: `stock_level_changes` (§6.2) — кто, когда, старое/новое значение `reorder_point`, `max_level`,
  `reorder_qty`, источник `MANUAL`/`FORECAST` и `forecastRunId`; видна на карточке товара в анализе и на экране
  складских остатков.
- Черновики заказов поставщику, созданные из рекомендации, — обычные заказы WS-2 с автором и заметкой
  «Utworzone z rekomendacji prognozy z {data}».

### 5.18 Время и даты

- Все недели и даты — Europe/Warsaw; «сегодня» = `LocalDate.now(clock.withZone(NexlifyTime.ZONE))`; моменты —
  `TIMESTAMPTZ`. Тесты: WZ в 23:30 UTC воскресенья перед сменой времени попадает в неделю понедельника по Warsaw;
  прогон в 00:10 понедельника не включает только что начавшуюся неделю.
- Сид и задание считают «последнюю полную неделю» одинаково (`ForecastWeeks.lastCompleteWeek(today)`).

## 6. Данные

### 6.1 analytics, `V5__demand_forecast.sql`

```sql
-- plan projection (copy of inventory V12 shape)
CREATE TABLE company_entitlements (
    company_id              UUID PRIMARY KEY,
    plan                    VARCHAR(32)  NOT NULL,
    modules                 VARCHAR(255) NOT NULL DEFAULT '',
    features                VARCHAR(255) NOT NULL DEFAULT '',
    max_warehouses          INT,
    max_users               INT,
    max_documents_per_month INT,
    version                 BIGINT       NOT NULL DEFAULT 0,
    updated_at              TIMESTAMPTZ  NOT NULL
);
INSERT INTO company_entitlements (company_id, plan, modules, features, version, updated_at)
SELECT company_id, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', 0, now()
FROM company_dim WHERE capabilities LIKE '%SELL%'
ON CONFLICT (company_id) DO NOTHING;

-- WZ lines of direct sales (DirectSaleIssued); reversal sets reversed_at
CREATE TABLE direct_sale_lines (
    document_id        UUID          NOT NULL,
    product_id         UUID          NOT NULL,
    company_id         UUID,                      -- null only on a placeholder created by an early reversal
    counterparty_id    UUID,
    counterparty_name  VARCHAR(255),
    warehouse_id       UUID,
    document_number    VARCHAR(32),
    sales_order_id     UUID,
    sales_order_number VARCHAR(32),
    posted_at          TIMESTAMPTZ,
    quantity           INT,
    revenue_net        NUMERIC(15,2),
    cost_net           NUMERIC(15,2),
    reversed_at        TIMESTAMPTZ,
    event_id           UUID,
    PRIMARY KEY (document_id, product_id)
);
CREATE INDEX ix_dsl_company_product ON direct_sale_lines (company_id, product_id, posted_at)
    WHERE reversed_at IS NULL;

-- PZ lines of direct purchases (DirectPurchaseReceived)
CREATE TABLE direct_purchase_lines (
    document_id           UUID          NOT NULL,
    product_id            UUID          NOT NULL,
    company_id            UUID,
    supplier_id           UUID,
    supplier_name         VARCHAR(255),
    warehouse_id          UUID,
    document_number       VARCHAR(32),
    purchase_order_id     UUID,
    purchase_order_number VARCHAR(32),
    order_date            DATE,
    sent_at               TIMESTAMPTZ,
    expected_date         DATE,
    posted_at             TIMESTAMPTZ,
    quantity              INT,
    amount_net            NUMERIC(15,2),
    reversed_at           TIMESTAMPTZ,
    event_id              UUID,
    PRIMARY KEY (document_id, product_id)
);
CREATE INDEX ix_dpl_company_product ON direct_purchase_lines (company_id, product_id, posted_at)
    WHERE reversed_at IS NULL;
CREATE INDEX ix_dpl_company_supplier ON direct_purchase_lines (company_id, supplier_id, posted_at)
    WHERE reversed_at IS NULL;

-- product identity and stock history from the inventory snapshot
CREATE TABLE product_dim (
    company_id  UUID         NOT NULL,
    product_id  UUID         NOT NULL,
    sku         VARCHAR(64)  NOT NULL,
    name        VARCHAR(255) NOT NULL,
    base_unit   VARCHAR(16)  NOT NULL,
    group_name  VARCHAR(128),
    status      VARCHAR(16)  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (company_id, product_id)
);
CREATE TABLE stock_snapshots (
    company_id     UUID          NOT NULL,
    product_id     UUID          NOT NULL,
    snapshot_date  DATE          NOT NULL,
    on_hand        INT           NOT NULL,
    available      INT           NOT NULL,
    on_order       INT           NOT NULL,
    value_net      NUMERIC(15,2) NOT NULL,
    PRIMARY KEY (company_id, product_id, snapshot_date)
);

CREATE TABLE forecast_settings (
    company_id              UUID         PRIMARY KEY,
    service_level           NUMERIC(4,3) NOT NULL DEFAULT 0.950,
    review_weeks            INT          NOT NULL DEFAULT 2,
    overstock_weeks         INT          NOT NULL DEFAULT 12,
    dead_stock_days         INT          NOT NULL DEFAULT 90,
    default_lead_time_days  INT          NOT NULL DEFAULT 14,
    version                 BIGINT       NOT NULL DEFAULT 0,
    updated_at              TIMESTAMPTZ  NOT NULL,
    updated_by_id           UUID,
    updated_by_email        VARCHAR(255),
    CONSTRAINT ck_fs_service_level CHECK (service_level IN (0.900, 0.950, 0.975, 0.990)),
    CONSTRAINT ck_fs_review CHECK (review_weeks BETWEEN 1 AND 8),
    CONSTRAINT ck_fs_overstock CHECK (overstock_weeks BETWEEN 4 AND 52),
    CONSTRAINT ck_fs_dead CHECK (dead_stock_days BETWEEN 30 AND 365),
    CONSTRAINT ck_fs_lead CHECK (default_lead_time_days BETWEEN 1 AND 180)
);
CREATE TABLE forecast_product_settings (
    company_id          UUID        NOT NULL,
    product_id          UUID        NOT NULL,
    lead_time_days      INT,
    excluded            BOOLEAN     NOT NULL DEFAULT FALSE,
    note                VARCHAR(500),
    version             BIGINT      NOT NULL DEFAULT 0,
    updated_at          TIMESTAMPTZ NOT NULL,
    updated_by_id       UUID,
    updated_by_email    VARCHAR(255),
    PRIMARY KEY (company_id, product_id),
    CONSTRAINT ck_fps_lead CHECK (lead_time_days IS NULL OR lead_time_days BETWEEN 1 AND 180)
);

CREATE TABLE forecast_runs (
    id                  UUID         PRIMARY KEY,
    company_id          UUID         NOT NULL,
    trigger             VARCHAR(16)  NOT NULL,
    scope_product_id    UUID,                         -- set for trigger PRODUCT
    status              VARCHAR(16)  NOT NULL,
    started_at          TIMESTAMPTZ  NOT NULL,
    finished_at         TIMESTAMPTZ,
    as_of_week          DATE         NOT NULL,        -- Monday of the last complete week
    snapshot_at         TIMESTAMPTZ,
    products            INT          NOT NULL DEFAULT 0,
    settings            JSONB        NOT NULL,
    error               TEXT,
    requested_by_id     UUID,
    requested_by_email  VARCHAR(255) NOT NULL,        -- 'system' for the nightly job
    CONSTRAINT ck_fr_trigger CHECK (trigger IN ('NIGHTLY','MANUAL','SETTINGS','PRODUCT')),
    CONSTRAINT ck_fr_status CHECK (status IN ('RUNNING','OK','FAILED'))
);
CREATE INDEX ix_fr_company ON forecast_runs (company_id, started_at DESC);

CREATE TABLE forecast_results (
    run_id              UUID          NOT NULL REFERENCES forecast_runs (id) ON DELETE CASCADE,
    company_id          UUID          NOT NULL,
    product_id          UUID          NOT NULL,
    status              VARCHAR(16)   NOT NULL,       -- §5.9
    demand_class        VARCHAR(16),                  -- SMOOTH|ERRATIC|INTERMITTENT|LUMPY
    method              VARCHAR(16),                  -- MA4|SES|SES_SEASONAL|SBA
    alpha               NUMERIC(4,2),
    history_weeks       INT           NOT NULL,
    velocity_4w         NUMERIC(12,2),
    velocity_13w        NUMERIC(12,2),
    velocity_52w        NUMERIC(12,2),
    last_sale_at        TIMESTAMPTZ,
    forecast_weekly     NUMERIC(12,2),                -- mean of weeks 1..⌈L⌉
    forecast            JSONB,                        -- 12 × {week, value, lo80, hi80}
    backtest            JSONB,                        -- k × {week, actual, forecast} of the chosen method
    candidates          JSONB,                        -- per method: wape, bias, mase, alpha
    seasonal_indices    JSONB,                        -- 12 values or null
    wape                NUMERIC(7,4),
    bias                NUMERIC(7,4),
    mase                NUMERIC(7,4),
    baseline_wape       NUMERIC(7,4),
    sigma_e             NUMERIC(12,4),
    lead_time_days      NUMERIC(6,2),
    lead_time_sd_days   NUMERIC(6,2),
    lead_time_source    VARCHAR(20),                  -- OVERRIDE|OBSERVED_PRODUCT|OBSERVED_SUPPLIER|DEFAULT
    lead_time_obs       INT,
    supplier_id         UUID,
    supplier_name       VARCHAR(255),
    dlt                 NUMERIC(12,2),
    safety_stock        NUMERIC(12,2),
    reorder_point       INT,
    order_up_to         INT,
    available           INT,
    on_order            INT,
    suggested_qty       INT,
    cover_weeks         NUMERIC(8,2),
    excess_qty          INT,
    excess_value        NUMERIC(15,2),
    current_rop_total   INT,                          -- Σ stock_levels.reorder_point
    purchased_26w       INT,
    sold_26w            INT,
    purchase_verdict    VARCHAR(16),                  -- TOO_MUCH|TOO_LITTLE|BALANCED|null
    PRIMARY KEY (run_id, product_id)
);
CREATE INDEX ix_fres_latest ON forecast_results (company_id, product_id, run_id);

CREATE TABLE forecast_audit (
    id           BIGSERIAL    PRIMARY KEY,
    at           TIMESTAMPTZ  NOT NULL,
    company_id   UUID         NOT NULL,
    actor_id     UUID,
    actor_email  VARCHAR(255) NOT NULL,
    action       VARCHAR(32)  NOT NULL,
    product_id   UUID,
    details      JSONB        NOT NULL
);
CREATE INDEX ix_fa_company ON forecast_audit (company_id, at DESC);
```

«Последний результат товара» — результат из самого позднего прогона со статусом `OK`, где товар был (`DISTINCT ON
(product_id) … ORDER BY finished_at DESC`); так прогон одного товара (`PRODUCT`) не стирает остальные.

### 6.2 inventory, `V30__stock_level_changes.sql`

```sql
ALTER TABLE stock_levels ADD COLUMN updated_at TIMESTAMPTZ;
ALTER TABLE stock_levels ADD COLUMN updated_by VARCHAR(255);

CREATE TABLE stock_level_changes (
    id                 UUID        PRIMARY KEY,
    company_id         UUID        NOT NULL,
    product_id         UUID        NOT NULL,
    warehouse_id       UUID        NOT NULL,
    at                 TIMESTAMPTZ NOT NULL,
    actor_id           UUID,
    actor_email        VARCHAR(255) NOT NULL,
    source             VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    forecast_run_id    UUID,
    old_reorder_point  INT, new_reorder_point INT,
    old_max_level      INT, new_max_level     INT,
    old_reorder_qty    INT, new_reorder_qty   INT,
    CONSTRAINT ck_slc_source CHECK (source IN ('MANUAL','FORECAST','IMPORT'))
);
CREATE INDEX ix_slc_product ON stock_level_changes (company_id, product_id, at DESC);
```

Каждый существующий путь записи `stock_levels` (три PUT `StockLevelController`, импорт min/max WS-1) пишет строку
истории в той же транзакции; запись без изменения значений строку не пишет.

### 6.3 inventory, сид `V917__seed_forecast_supplier.sql`

Второй поставщик Agro-Pol «Pak-Serwis sp. z o.o.» (`91700000-0000-0000-0000-000000000001`, `is_supplier`), чтобы
история цен показывала сравнение поставщиков и ссылки вели на существующую карточку. `ON CONFLICT DO NOTHING`.

## 7. API

Все пути analytics — под `/api/v1/analytics/` (маршрут Gateway `analytics-api` уже есть). Компания — только из
`TenantContext.requireCompanyId()`. Количества — числа, деньги — строки `"12.45"` (как в остальной аналитике),
проценты — доли (`0.1834`).

### 7.1 Прогноз и дозаказ (`FORECAST`, `READ`)

| Метод и путь | Ответ |
| :-- | :-- |
| `GET /replenishment?status=&q=&supplierId=&sort=` | `{run: {id, trigger, finishedAt, requestedByEmail, asOfWeek} \| null, settings, counts: {ORDER_NOW: 2, …}, items: [{productId, sku, name, unit, status, demandClass, method, velocity4w, velocity13w, forecastWeekly, wape, wapeQuality, leadTimeDays, leadTimeSource, safetyStock, reorderPoint, currentRopTotal, available, onOrder, suggestedQty, coverWeeks, excessQty, excessValue, purchaseVerdict, supplier: {id, name} \| null}]}` |
| `GET /replenishment.csv` | те же строки, `;`, UTF-8 с BOM, польские заголовки |
| `GET /replenishment/{productId}` | всё из строки + `history` (недели 156: `{week, direct, market}`), `forecast[12]`, `backtest[]`, `candidates[]`, `seasonality: {indices[12], strength, years: [{year, months[12]}]}`, `leadTime: {days, sdDays, source, observations: [{purchaseOrderNumber, supplierName, sentOn, firstReceiptOn, documentNumber, days}]}`, `calculation: {z, serviceLevel, L, sigmaE, d, sigmaL, dlt, ss, rop, reviewWeeks, orderUpTo, position}`, `levels: [{warehouseId, code, reorderPoint, maxLevel, reorderQty}]`, `runs: [{runId, finishedAt, trigger, requestedByEmail, method, forecastWeekly, reorderPoint, wape}]` (последние 20), `productSettings` |
| `GET /forecast/runs?limit=20` | список прогонов компании |
| `GET /forecast/settings` · `GET /forecast/audit?productId=&limit=50` | настройки; журнал действий |

### 7.2 Управление (`FORECAST`, `MANAGE`)

| Метод и путь | Тело → ответ |
| :-- | :-- |
| `POST /forecast/runs` | — → 200 прогон (синхронно); 409 `FORECAST_RUN_TOO_SOON` с `nextAllowedAt` |
| `PUT /forecast/settings` | `{serviceLevel, reviewWeeks, overstockWeeks, deadStockDays, defaultLeadTimeDays, version}` → настройки + прогон `SETTINGS` (если не мешает ограничение — иначе настройки сохранены, в ответе `runDeferred: true`) |
| `PUT /forecast/products/{productId}/settings` | `{leadTimeDays \| null, excluded, note, version}` → настройки товара + результат прогона `PRODUCT` |

### 7.3 Все тарифы (`READ`)

| Метод и путь | Ответ |
| :-- | :-- |
| `GET /stock-health?deadDays=` | `{asOf, ageing: [{bucket, qty, valueNet}], totals, items: [{productId, sku, name, available, valueNet, ageing[5], velocity4w, velocity13w, velocity52w, trend, lastSaleAt, daysWithoutSale, coverWeeks, status}]}` |
| `GET /products/{productId}/sales?weeks=52` | недельные продажи по каналам, скорость, выручка — для карточки без `FORECAST` |
| `GET /purchase-prices?from=&to=&supplierId=` | `{items: [{productId, sku, name, lastPrice, lastSupplier, avgPrice, prevAvgPrice, changePct, minPrice, maxPrice, receipts}], spendByMonth: [{month, supplierId, supplierName, amountNet}], topIncreases[]}` |
| `GET /purchase-prices/{productId}` | `{receipts: [{postedAt, documentNumber, purchaseOrderNumber, supplierName, quantity, unitPrice, amountNet, leadTimeDays}], suppliers: [{supplierId, name, avgPrice, lastPrice, receipts, avgLeadTimeDays}], cheapestSupplierId}` |
| `GET /costs?from=&to=` | по товару и каналу: `revenueNet`, `costNet`, `marginNet`, `marginPct`, `soldQty`, `linesWithoutCost` |

`from`/`to` — даты, по умолчанию последние 90 дней; диапазон > 3 лет → 400 `VALIDATION_FAILED`.

### 7.4 Ошибки

| Код | Статус | Когда |
| :-- | :-- | :-- |
| `FORECAST_RUN_TOO_SOON` | 409 | ручной прогон раньше 10 минут после предыдущего ручного/настроечного |
| `FORECAST_SETTINGS_INVALID` | 422 | значение вне допустимого (уровень обслуживания не из списка, диапазоны §5.12) |

Существующие: `FEATURE_NOT_IN_PLAN` 402, `NOT_FOUND` 404 (чужой или неизвестный товар), `VALIDATION_FAILED` 400,
`DEPENDENCY_UNAVAILABLE` 503 (снимок `inventory`), оптимистическая блокировка настроек — существующий
`OptimisticLockProblemAdvice` (409). Таблица идёт в `docs/contracts/error-codes.md` (`extract_error_codes.py --check`).

### 7.5 Изменения событий

`DirectSaleIssued` + `counterpartyName`; `DirectPurchaseReceived` + `counterpartyName`, `purchaseOrderDate`,
`purchaseOrderSentAt`, `expectedDate` (§5.2). JSON-схемы в `docs/contracts/events/schemas` — аддитивно.

### 7.6 inventory

| Метод и путь | Роль | Что |
| :-- | :-- | :-- |
| `GET /api/v1/internal/inventory/companies/{companyId}/replenishment-snapshot` | `SYSTEM_INTERNAL` | §5.10: `{asOf, products: [{productId, sku, name, baseUnit, groupName, status, onHand, reserved, blocked, available, onOrder, valueNet, avgUnitCost, ageing: [{bucket, qty, valueNet}], lastReceiptAt, lastIssueAt, levels: [{warehouseId, code, reorderPoint, maxLevel, reorderQty}], lastSupplier: {id, name} \| null}]}` |
| `PUT /api/v1/inventory/warehouses/{warehouseId}/stock-levels/{productId}` | существующая | тело дополнено необязательными `source` (`MANUAL` по умолчанию, `FORECAST`) и `forecastRunId` |
| `GET /api/v1/inventory/products/{productId}/stock-level-changes?limit=50` | чтение складских остатков | история §6.2 |

## 8. Экраны

Новая группа меню **«Analiza»** (`FE/workspaces/analysis-menu.ts`, приём `trade-menu.ts`, `MenuItemType.GROUP`, без
`module`) после «Finanse» в `warehouse/menu.ts` и `supplier/menu.ts`: **Dozamawianie · Rotacja i wiekowanie · Ceny i
koszty**. Маршруты `/supplier/inventory/analysis/…`; права — новые ключи `analysis.read` (OWN, WSV, SAL, CFN, BUY) и
`analysis.manage` (OWN, WSV, BUY) в `FE/lib/access/permissions.ts`. Закупщик (BUY) пункта меню, как и в WS-2/WS-4, не
получает (нет пространства склада) — права на бэкенде есть. Тексты — пространство имён `analysis`
(`FE/locales/{pl,en,ru}/analysis.json`), польский — образец, en/ru синхронны; ключи `supplier.sales.forecast.*`
заглушки удаляются. API — `FE/api/analytics/forecast.ts`, `…-types.ts`, фикстуры с тестом честности. Фичи —
`FE/features/analysis/**`. Графики — существующие `ChartCard` и библиотека графиков ABC/XYZ.

| ID | Путь | Тариф | Содержание |
| :-- | :-- | :-- | :-- |
| SCR-A01 | `/supplier/inventory/analysis/replenishment` | Pro | Плашки-счётчики статусов (клик = фильтр); строка «Przeliczono … przez …» с «Przelicz teraz» и «Historia przeliczeń» (боковая панель); таблица §7.1 (поиск, фильтры статуса и поставщика, сортировка по статусу); у строки — «Zamów» и «Ustaw punkt zamówienia»; выбор строк → «Utwórz zamówienia» (черновики по поставщикам); «Ustawienia prognozy» (диалог с историей изменений); CSV |
| SCR-A02 | `/supplier/inventory/analysis/products/$productId` | частично | Шапка (sku, название, статус, поставщик). Блоки: «Sprzedaż» (недели по каналам, скорость, тренд — все тарифы); «Prognoza» (история + прогноз + интервал 80 % + окно проверки, метод и ошибка с оценкой, сравнение с MA4, кандидаты в «Szczegóły») — Pro; «Sezonowość» (индексы, наложение лет) — Pro; «Punkt zamówienia» (формула с подставленными числами, точки по складам, «Ustaw punkt zamówienia», история изменений) — Pro; «Czas dostawy» (наблюдения, источник, «Zmień czas dostawy») — Pro; «Ceny zakupu» (график и таблица — все тарифы); «Historia przeliczeń» — Pro |
| SCR-A03 | `/supplier/inventory/analysis/stock-health` | все | Корзины возраста (столбцы: количество и стоимость), таблица §7.3 с фильтром статуса, порог неликвида; ссылки на A02 и на партии (SCR-303) |
| SCR-A04 | `/supplier/inventory/analysis/prices` | все | Вкладки «Ceny zakupu» (таблица по товарам, «Największe podwyżki», фильтр поставщика), «Wydatki» (по месяцам и поставщикам), «Koszty i marża» (по товарам и каналам); CSV |

**Действия на A01/A02.**
- «Ustaw punkt zamówienia»: диалог со складами товара (по умолчанию — единственный склад или склад последней PZ), поле
  с рекомендованным ROP (можно изменить), текущее значение; вызывает PUT `inventory` с `source = FORECAST`,
  `forecastRunId`. Рекомендация по компании целиком переносится на выбранный склад — это сказано в диалоге.
- «Zamów» / «Utwórz zamówienia»: создаёт через существующий API WS-2 черновики `DRAFT` заказов поставщику (поставщик =
  последний поставщик, склад = склад последней PZ, количество = рекомендованное, цена = последняя цена) с заметкой
  §5.17 и открывает первый (или список). Товары без поставщика — сообщение «wybierz dostawcę» и переход на пустой
  черновик. Никакой отправки поставщику.
- Без `FORECAST` (`useHasFeature('FORECAST') === false`): A01 и Pro-блоки A02 показывают замок «Prognoza i
  dozamawianie są dostępne w planie Magazyn Pro» и кнопку, открывающую `PlanUpgradeDialog`; ответ 402 обрабатывается
  существующим баннером ошибок тарифа.

**Заглушка.** `FE/features/supplier/analytics/ForecastScreen.tsx` удаляется; маршрут `/supplier/inventory/forecast`
перенаправляет на A01; SCR-225 в `screens.ts` заменён записью A01; путь убирается из `SELLER_INVENTORY_PATHS`; вкладка
«Prognoza» в `ReportsNav` ведёт на A01.

Состояния: загрузка — скелетоны; нет прогонов — «Prognoza nie była jeszcze liczona» + «Przelicz teraz»; нет товаров —
пояснение; 503 — «Usługa chwilowo niedostępna»; 403 — экрана нет в меню, прямой переход — страница запрета. Ширина
1280 и 1440 px проверяется в настоящем браузере.

## 9. Пример объяснения на экране (A02, блок «Punkt zamówienia»)

> Sprzedaż prognozowana: **40,0 szt./tydz.** (wygładzanie wykładnicze, α = 0,2; błąd 18 % — dobra).
> Czas dostawy: **10 dni** ± 2 (Dostawca Rolny, 6 dostaw).
> Popyt w czasie dostawy: 40,0 × 1,43 tyg. = **57,1 szt.**
> Zapas bezpieczeństwa (poziom obsługi 95 %): 1,645 × √(1,43 × 12,0² + 40,0² × 0,29²) = **30,2 szt.**
> **Punkt zamówienia: 88 szt.** (w magazynach ustawiono: 40).
> Dostępne 60 + w drodze 0 = 60 ≤ 88 → **Zamów teraz 108 szt.** (do poziomu 168 = 88 + 2 tyg. × 40).

## 10. Сиды (стенд, профиль `local`)

`AMIG/seed/R__analytics_forecast_seed.sql` (повторяемый, удаляет свои строки по префиксу id `a5…`/документов `95…`,
детерминированные функции номера недели, без `random()`, даты относительно `current_date` — как
`R__analytics_demo_seed.sql`):
- `company_entitlements`: Agro-Pol (`…020`) — `MAGAZYN_PRO`, Mega-Trade (`…030`) — `MAGAZYN` (показ замка),
  Hurtownia Bałtyk (`…010`) — `START`; `version = 0`, чтобы настоящие события заменили строки.
- `forecast_settings` Agro-Pol по умолчанию.
- `direct_sale_lines` за 104 полные недели по 8 товарам Agro-Pol (`30000000-…-0001`, `…0004`, `…0007`…`…0012`,
  сортировка по sku), покупатели — контрагенты V914, WZ `WZ/{ГГГГ}/{ММ}/9xxx`. Профили спроса:
  1. `FS-23-500` — регулярный с сильной сезонностью (пик апрель–июль, индекс ≈ 1,8; зима ≈ 0,4) → `SES_SEASONAL`;
  2. `FS-20-500` — регулярный с ростом ≈ 1 % в неделю, без сезона → `SES`;
  3. `TP-48-66` — большой стабильный объём, малая вариация → низкая WAPE;
  4. `RN-M-100` — прерывистый (продажи в ≈ 30 % недель) → `SBA`;
  5. `CP-PRO-5` — комковатый (редкие крупные продажи) → `SBA`, высокая WAPE (честная «niska»);
  6. `CP-ODT-10` — зимняя сезонность (обратная);
  7. `CP-FL-5` — продажи прекратились 20 недель назад → `DEAD`, если в `inventory` есть остаток;
  8. `NO-50-1000` — продажи только 6 последних недель → `NO_HISTORY`.
- `order_facts`/`order_line_facts` (id `a5000000-…`) за 52 недели по товарам 1 и 3 с покупателями Bałtyk и Mega-Trade —
  показывает оба канала на одном графике.
- `direct_purchase_lines`: PZ раз в 3–5 недель по товарам 1–6 от Dostawca Rolny (`91400000-…-003`, срок 5–9 дней) и
  Pak-Serwis (`91700000-…-001`, срок 12–16 дней); цены растут ≈ 8 % за 2 года, у Pak-Serwis на 3–5 % дешевле;
  `order_date`/`sent_at` заказов `ZZ/…` за 5–16 дней до PZ.
- Прогоны не сидируются: первый пересчёт делает задание или кнопка (e16 нажимает её).

**Калибровка** (задача плана): масштаб спроса каждого товара подбирается под фактические остатки Agro-Pol в
`inventory` (сиды V900+), чтобы после пересчёта в списке были как минимум `ORDER_NOW`, `OK`, `OVERSTOCK`, `DEAD` и
`NO_HISTORY`. Итог калибровки записывается в комментарий сида.

## 11. Проверка

### 11.1 Юнит (`forecast.domain`, `forecast.service`)
- Золотые ряды §14 с точными числами: SES (уровни, прогноз, WAPE, смещение, RMSE, MASE), SBA, сезонные индексы,
  классификация на порогах (ADI 1,32 / 1,33; CV² 0,49 / 0,50), выбор метода при равенстве, `NO_HISTORY` на 7/8 неделях,
  k < 4 → нет ошибки, ΣA = 0 → WAPE не определена.
- Срок поставки: источник по порядку, первая живая PZ, сторно первой, отрицательное наблюдение, `sent_at = null`.
- ROP/SS/S/рекомендация/статусы на границах (позиция = ROP, = ROP + 1 неделя, покрытие = порогу), `d = 0`, z-таблица.
- Недели: DST, понедельник 00:10, неделя месяца по четвергу.
- «Za dużo / za mało» — все ветви §5.13.
- Детерминизм: двойной прогон того же ряда даёт побайтно равный JSON.

### 11.2 Интеграционные (Testcontainers + Kafka, WireMock для `inventory`)
- Группа `analytics-demand`: `DirectSaleIssued` → строки; сторно → `reversed_at`; сторно раньше исходного; повтор
  события; `DirectPurchaseReceived` с новыми полями и без них (старые события); `CompanyEntitlementsChanged` с меньшей
  версией не применяется. `DirectTradeEventsIgnoredTest` группы `analytics-projections` по-прежнему зелёный.
- Прогон: снимок WireMock → `product_dim`, `stock_snapshots`, `forecast_results`; `inventory` 503 → прогон `FAILED`,
  экран 503; ночное задание берёт только компании с `FORECAST`, ShedLock (`ScheduledJobsLockTest`).
- Контроллеры: 402 без `FORECAST` на всех путях §7.1–7.2 и 200 на §7.3; 403 `WAREHOUSE_OPERATOR`; `SALES_MANAGER`
  → 403 на §7.2; изоляция двух компаний (чужой `productId` → 404, результаты и прогоны не видны); ограничение 10 минут;
  оптимистическая блокировка настроек; аудит «до/после».
- inventory: снимок (две компании, архивный товар с остатком и без, корзины возраста на границах 30/31 дня, «в пути» по
  частично принятому заказу), история `stock_level_changes` на всех путях записи, `source = FORECAST`, поля событий.

### 11.3 Фронтенд (vitest)
A01–A04, замок без `FORECAST`, диалоги «Ustaw punkt zamówienia», «Utwórz zamówienia», «Ustawienia prognozy»,
редирект заглушки, меню «Analiza» (кому видно), права, честность фикстур.

### 11.4 E2E e16 (настоящий бэкенд)
`frontend/e2e/real-backend-e16-analytics-forecast.spec.ts`, по образцу e15 (новая фирма на прогон, `E16_RUN`,
скриншоты в `docs/superpowers/w2-screens/`, `track5xx`, `dltTotals`):

*Часть A — новая фирма, живые события и тариф.*
1. Регистрация фирмы на `START` (только склад) → «Analiza → Rotacja i wiekowanie» открывается; «Dozamawianie» —
   замок и диалог апгрейда; `GET /analytics/replenishment` → 402 `FEATURE_NOT_IN_PLAN`. Скриншот `e16-01-lock`.
2. Смена плана на Magazyn Pro (путь WS-0) → ожидание, пока `replenishment` вернёт 200 (проекция тарифа).
3. Товар, поставщик по NIP, покупатель; заказ поставщику 100 × 10,00 отправлен, PZ; второй заказ 50 × 11,00, PZ;
   заказ покупателя 30, WZ. Ожидание (опрос), пока `purchase-prices/{productId}` вернёт 2 поставки.
4. «Ceny i koszty»: последняя цена 11,0000, изменение +10,00 %, два поставщика-заказа; «Rotacja»: доступно 120,
   последняя продажа сегодня. Скриншот `e16-02-prices`.
5. «Przelicz teraz» → прогон в «Historia przeliczeń» с e-mail автора; товар «Za mało historii»; повторное нажатие →
   сообщение `FORECAST_RUN_TOO_SOON`.
6. Кладовщик: нет группы «Analiza», `GET /analytics/stock-health` → 403.

*Часть B — Agro-Pol (сид), чтение и обратимые действия.*
7. Вход админом Agro-Pol → A01 → «Przelicz teraz» (если 409 — ждём `nextAllowedAt` не дольше 1 прогона теста или
   используем свежий ночной результат) → ≥ 7 строк, есть «Zamów teraz» и «Martwy zapas». Скриншот `e16-03-replenishment`.
8. A02 `FS-23-500`: график с прогнозом и окном проверки, метод «z sezonowością», «Błąd prognozy … %», блок
   сезонности, формула точки заказа. Скриншот `e16-04-product`.
9. «Zmień czas dostawy» → 21 день → новый ROP больше прежнего; в журнале «PRODUCT_SETTINGS_UPDATED 7 → 21» с
   e-mail. Затем значение очищается (возврат к наблюдаемому).
10. «Ustaw punkt zamówienia» на складе SZC1 → история изменений показывает `FORECAST`, автора, старое/новое; затем
    прежнее значение возвращается тем же диалогом (две строки истории).
11. «Zamów» для товара «Zamów teraz» → черновик `ZZ/…` с поставщиком и количеством = рекомендованному; черновик
    удаляется/отменяется (уборка). Скриншот `e16-05-draft-po`.
12. A04 «Koszty i marża» и «Wydatki» отображаются; ни одного 5xx, ни одного сообщения в `*.DLT`.

E2E e01–e15 — без правок.

### 11.5 Ворота
`scripts/remote.sh check analytics inventory`; JaCoCo ≥ 75 % строк и ветвей — в `backend/analytics/build.gradle`
`coverageIncludes` добавляется `com.marianciuc.nexifly.analytics.forecast*` и `…analytics.plan*` (`*.web*`
исключён), в `inventory` — пакет снимка; ArchUnit без роста (новые срезы вне циклов); коды ошибок; контракты
(`check_contracts.sh`, события); замороженный OpenAPI `analytics.json` и `inventory.json` (аддитивно, осознанно);
`frontend-api-map.md`; CI `frontend`, `k8s` (новые переменные analytics).

## 12. Совместимость с маркетплейсом

- Таблицы и классы маркетплейсных витрин не меняются. Новые таблицы не пересекаются с существующими
  (`stock_facts` ≠ `stock_snapshots`, `company_dim` ≠ `product_dim`).
- Группа `analytics-projections` и `analytics-profit-marts` не получают новых типов событий.
- Новые поля событий `inventory` аддитивны; `billing` и `orders` событий WS-2 не читают.
- Ручной путь точек заказа в `inventory` работает как раньше; добавлена только история.
- ABC/XYZ и тренд продаж маркетплейса остаются маркетплейсными (перевод их на единый ряд — бэклог).

## 13. Порядок работ и риски

Порядок (≈ 15 задач плана):
1. inventory: поля событий `TradeEvents` + контракт + тесты.
2. inventory: внутренний снимок пополнения + тесты изоляции.
3. inventory: `V30` история точек заказа, `source`, эндпоинт истории; сид `V917`.
4. analytics: `V5`, срез `plan` (проекция тарифа), группа `analytics-demand`, проектор прямых событий.
5. `forecast.domain`: недели, классификация, SES, SBA, сезонность, проверка на истории, выбор — золотые тесты §14.
6. `forecast.domain`: срок поставки, SS, ROP, S, статусы, «za dużo/za mało».
7. analytics: клиент снимка, `product_dim`, `stock_snapshots`; k8s/dev переменные.
8. analytics: прогоны (ручной, настроечный, товарный), ночное задание, ограничение, аудит, хранение.
9. analytics: эндпоинты §7.1–7.2, гейт, роли, CSV, изоляция.
10. analytics: §7.3 — здоровье запаса, продажи товара, цены, затраты.
11. Сид `R__analytics_forecast_seed.sql` и калибровка на стенде (`scripts/remote.sh up`).
12. Фронтенд: API, фикстуры, меню «Analiza», маршруты, редирект, i18n.
13. Фронтенд: A01 с диалогами и действиями.
14. Фронтенд: A02, A03, A04.
15. e16, скриншоты, ворота, контракты, OpenAPI, vault (заметки 26, 61; ADR в 28 — «прогноз в analytics, остатки
    снимком из inventory»; методы прогноза для глав 3–4).

Риски: (1) срок хранения Kafka меньше ожидаемого — старые события WS-0/WS-2 не дойдут до новой группы; смягчение:
`V5` заполняет тарифы, сид — историю, план проверяет `retention.ms`; (2) снимок `inventory` медленный у большой фирмы —
смягчение: один запрос на блок, индекс по `company_id`, таймаут клиента 10 с, ночное задание по одной компании;
(3) калибровка сида зависит от остатков `inventory`, которые меняют другие E2E — смягчение: e16 проверяет наличие
статусов, а не конкретные товары; (4) объяснимость против точности — сознательно выбраны простые методы, ошибка
честно показывается, плохая WAPE — не провал, а информация; (5) фронтенд A02 большой — блоки отдельными компонентами.

## 14. Примеры с цифрами (входят в тесты)

### 14.1 SES, α = 0,2, проверка на истории
Ряд (шт./нед.): 10, 12, 8, 11, 9, 14. ℓ₁ = 10.

| t | y | F = ℓₜ₋₁ | e = y − F | ℓₜ |
| :-- | :-- | :-- | :-- | :-- |
| 2 | 12 | 10,0000 | 2,0000 | 10,4000 |
| 3 | 8 | 10,4000 | −2,4000 | 9,9200 |
| 4 | 11 | 9,9200 | 1,0800 | 10,1360 |
| 5 | 9 | 10,1360 | −1,1360 | 9,9088 |
| 6 | 14 | 9,9088 | 4,0912 | 10,72704 |

Прогноз на следующую неделю 10,73. Окно проверки t = 3…6 (α фиксировано для примера): Σ|e| = 8,7072, ΣA = 42 →
WAPE = 20,73 %; Σ(F − A) = −1,6352 → смещение −3,89 % (занижает); RMSE σ_e = √(24,95481344 / 4) = 2,4977;
MASE: знаменатель по неделям до окна |12 − 10| = 2 → (8,7072 / 4) / 2 = 1,0884.

### 14.2 Croston–SBA, α = 0,1
Ряд: 0, 0, 5, 0, 0, 0, 4, 0, 6. Инициализация: z = 5, p = 3. Неделя 7 (q = 4): z = 5 + 0,1·(4 − 5) = 4,9;
p = 3 + 0,1·(4 − 3) = 3,1. Неделя 9 (q = 2): z = 4,9 + 0,1·(6 − 4,9) = 5,01; p = 3,1 + 0,1·(2 − 3,1) = 2,99.
F = 0,95 · 5,01 / 2,99 = 1,5918 шт./нед. Классификация: ADI = 9 / 3 = 3,0; ненулевые 5, 4, 6: μ = 5, σ = 1
(выборочное) → CV² = 0,04 → `INTERMITTENT`.

### 14.3 Сезонные индексы
Два полных года, средний недельный спрос 20,0; в неделях мая — 30,0, декабря — 8,0 (после нормировки) → I₅ = 1,50,
I₁₂ = 0,40. Уровень SES десезонализированного ряда 21,0 → прогноз недели мая 31,5, недели декабря 8,4.
max/min ≥ 1,5 → «Sezonowość: wyraźna» (если сезонная модель выиграла проверку).

### 14.4 Точка заказа и рекомендация
d = 40,0 шт./нед.; σ_e = 12,0; срок 10 дней (L = 1,428571 нед.), σ_L = 2 дня (0,285714 нед.); уровень 95 %
(z = 1,6449); R = 2 нед.; доступно 60, в пути 0.
- DLT = 40 · 1,428571 = 57,1429.
- SS = 1,6449 · √(1,428571 · 144 + 1 600 · 0,081633) = 1,6449 · √(205,7143 + 130,6122) = 1,6449 · 18,3392 = 30,1662.
- ROP = ⌈87,3091⌉ = 88; S = ⌈87,3091 + 80⌉ = 168; позиция 60 ≤ 88 → `ORDER_NOW`, рекомендовано 168 − 60 = 108.
- Тот же товар с доступным 900: порог излишка = прогноз на 1,4286 + 2 + 12 = 15,4286 нед. = 617,14 → 900 > 617,14 →
  `OVERSTOCK`, излишек 900 − 618 = 282, при себестоимости 12,50 — 3 525,00 zł.
- `ORDER_SOON` при позиции 89…128 (ROP + 40).

### 14.5 Срок поставки
`ZZ/2026/11/0004` отправлен 03.11, PZ 10.11 (7 дней), допоставка PZ 14.11 — не учитывается. `ZZ/2026/11/0007` без
`sent_at`, `order_date` 12.11, первая PZ 20.11 сторнирована, следующая 21.11 → 9 дней. Третье наблюдение 5 дней →
L = 7,0 дней, σ_L = 2,0 дня, источник `OBSERVED_PRODUCT` (3 наблюдения пары).

### 14.6 Цены
PZ 40 шт. на 498,00 → 12,4500; PZ 60 шт. на 780,00 → 13,0000. Средневзвешенная 1 278,00 / 100 = 12,7800; изменение
последней к предыдущей +4,42 %.

### 14.7 «Za dużo / za mało»
26 недель: закуплено 900, продано 600 → K = 1,50 > 1,25; покрытие 31 нед. > L + R + 12 = 18 → «Kupujemy za dużo:
kupiono 900 szt., sprzedano 600 szt. (×1,50); zapas na 31 tyg., potrzeba 18».

## 15. Review focus — пять мест, где вероятнее всего ошибка

1. **Утечка будущего в проверке на истории.** Подбор α, инициализация, сезонные индексы и MA4 в точке t должны
   видеть только недели < t. Сезонные индексы, посчитанные по всему ряду и применённые в окне проверки, — самая
   вероятная ошибка. Проверять: тест, где изменение последней недели не меняет прогноз ни одной точки окна до неё.
2. **Недели и часовой пояс.** Перевод `Instant` в неделю через UTC, включение неполной текущей недели, месяц недели не
   по четвергу. Проверять: тесты §11.1 про DST и понедельник 00:10.
3. **Сторно и двойной счёт.** Сторно как отрицательная строка в неделе отмены, повтор события, PZ без заказа в истории
   цен, `offer_id` маркетплейса, совпавший с товаром другой компании (фильтр по `seller_company_id` обязателен).
4. **Изоляция и гейт.** Любой новый запрос без `company_id`, любой путь §7.1–7.2 без `requireFeature`, снимок с id из
   параметра запроса вместо `TenantContext`. Проверять: тест двух компаний на каждый эндпоинт, тест 402 на каждый
   Pro-эндпоинт.
5. **Округление и деление.** Деление на ноль (d = 0, ΣA = 0, знаменатель MASE, ненулевых продаж нет), `BigDecimal`
   через `equals`, проценты на фронтенде в `number` с бесконечностью. Проверять: ветви «не определено» в API (`null`
   + причина) и на экране («—» с подсказкой).

## 16. Бэклог (сознательно не делаем)

Прогноз и точки заказа по складам; перераспределение по прогнозу; цензурированный спрос (дни без остатка), промо,
праздники; Holt-Winters с трендом, ARIMA, ML; уровень обслуживания по ABC; MOQ, кратность, EOQ; автоматическая
отправка заказов и автоматическое изменение точек заказа ночью; цены покупок на маркетплейсе; PZ без заказа и
открытие остатков в истории цен; цены из фактур поставщика по строкам; landed cost (PZK) в цене; товары с единицей
офера ≠ базовой; риск просрочки по срокам годности; перевод ABC/XYZ и тренда продаж на единый ряд обоих каналов;
события `ForecastComputed` и уведомления «pora zamówić» по e-mail; история трафика «прогноз прошлых прогонов против
факта» в виде графика (данные уже хранятся).

## 17. Что оставлено плану

Точные имена классов внутри `forecast`, раскладка JSONB-полей результата, тексты сообщений и подсказок, порядок
колонок таблиц, иконки меню, точные ключи i18n, способ ожидания проекций в e16. Всё остальное — решения, а не
предложения.

## 18. Решения исполнителя (владелец может отменить)

1. Прогноз и аналитика живут в `analytics` (срезы `forecast` и `plan`); `inventory` даёт снимок, поля событий и историю точек заказа; новый сервис не заводится (§5.1).
2. Прямые события принимает новая группа `analytics-demand`; маркетплейсные витрины и их тесты «игнорирования» не меняются; догрузка — перечитыванием удерживаемых топиков (§5.2).
3. Сторно WZ/PZ помечает исходную строку (`reversed_at`), а не добавляет отрицательную в неделю отмены (§5.2).
4. В события WS-2 аддитивно добавлены `counterpartyName`, даты заказа поставщику (§5.2, §7.5).
5. Ключ товара — `product_id` компании; спрос маркетплейса — по `offer_id` на дату заказа без отменённых; в прогноз идут только товары из снимка `inventory` (§5.3).
6. Ведро — ISO-неделя по Europe/Warsaw, текущая неполная неделя исключена, глубина до 156 недель (§5.3).
7. Классификация Syntetos–Boylan (ADI/CV²) определяет кандидатов; < 8 недель — `NO_HISTORY` (§5.4).
8. Методы: MA4 (эталон), SES (α из сетки), SES с месячными индексами (≥ 2 лет), Croston–SBA (α = 0,1); детерминированно (§5.5, §5.6).
9. Сезонность применяется, только если выиграла проверку на истории; индексы показываются всегда (§5.6).
10. Проверка — rolling origin на шаг вперёд по последним ≤ 13 неделям без утечки будущего; выбор по WAPE с приоритетом простоты (§5.7).
11. Пользователю показываются WAPE (главная), смещение, MASE и сравнение с MA4; σ_e = RMSE ошибок идёт в страховой запас (§5.7).
12. Срок поставки — из «заказ отправлен (или дата заказа) → первая живая PZ», с порядком источников override → пара товар-поставщик → поставщик → значение компании 14 дней (§5.8).
13. SS = z·√(L·σ_e² + d²·σ_L²), уровень обслуживания из 4 значений, по умолчанию 95 %; ROP = ⌈DLT + SS⌉; S = ROP + спрос за R (§5.9).
14. Всё по компании в целом; перенос точки заказа на выбранный склад делает человек (§5.9, §8).
15. Остатки, партии, «в пути» и точки заказа analytics читает внутренним снимком `inventory` по HTTP системной учётной записью, а не из событий (§5.10).
16. Пересчёт — ночью 03:30 с ShedLock только для компаний с `FORECAST` и по кнопке с ограничением 10 минут; на события не пересчитывается (§5.11).
17. Настройки прогона компании и товара в analytics, с версией и аудитом (§5.12).
18. «За много / за мало» — статус сейчас + отношение закупок к продажам за 26 недель с объяснением в числах (§5.13).
19. Неликвиды и возраст — из партий снимка; порог 90 дней по умолчанию (§5.14).
20. История цен — только PZ по заказам поставщику; фактуры поставщика не используются (§5.15).
21. Под `FORECAST` — прогноз, дозаказ, сезонность, настройки; скорость, неликвиды, цены и затраты — на всех тарифах; проверка на бэкенде проекцией тарифа в analytics (§5.16).
22. Роли: чтение — OWN, WSV, SAL, CFN, BUY; управление — OWN, WSV, BUY; кладовщик не видит (§5.16).
23. История: прогоны с автором и сохранёнными результатами, журнал настроек, история точек заказа в `inventory`, черновики заказов с заметкой (§5.17).
24. Прогноз никогда не меняет склад и не создаёт отправленных заказов сам — только черновики по действию человека (§2, §8).
25. Новая группа меню «Analiza» в пространствах склада и продавца; заглушка SCR-225 удалена с редиректом (§8).
26. Демо-история — отдельный повторяемый сид analytics на 104 недели для реальных товаров Agro-Pol плюс второй поставщик в `inventory` V917 (§10).

## 19. Вопросы, на которые может ответить только владелец

1. **Что именно продаётся в Magazyn Pro?** Предложено: прогноз, дозаказ, сезонность — Pro; скорость продаж,
   неликвиды, цены и затраты — на всех тарифах. *По умолчанию:* так.
2. **Допускает ли руководитель диплома классические методы (SES, Croston–SBA, сезонные индексы) без ML?** От этого
   зависят главы 3–4. *По умолчанию:* классические методы с честной проверкой на истории; ML — бэклог.
3. **Можно ли когда-нибудь разрешить системе самой менять точки заказа (ночью, по рекомендации)?** *По умолчанию:*
   нет, только человек, с историей.
4. **Нужен ли прогноз по складам в WS-5**, если у клиентов несколько складов (у Agro-Pol их три)? *По умолчанию:* по
   компании; по складам — бэклог.
5. **Учитывать ли покупки на маркетплейсе (фирма как покупатель) в истории закупочных цен?** *По умолчанию:* нет (товар
   продавца ≠ товар покупателя, нужна связка), бэклог.
