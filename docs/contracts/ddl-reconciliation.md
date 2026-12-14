# Сверка DDL: Flyway (живая БД) ↔ заметка 07 (BL-15 / F-23)

Дата: 2026-11-26. Источник «actual» — `pg_dump --schema-only -n <schema>` по живой БД `nexlify` (compose `nexlify-postgres`)
плюс запросы к `pg_constraint` и `pg_index`. Цель — vault `20-Architecture/07 - Модели данных и Реляционные схемы (PostgreSQL DDL)`
(§1 принципы и общие таблицы, §2 users, §5 logistics — полный DDL, §3/§4/§6–§10 и §10b — перечни таблиц, §10a чек-лист),
общие таблицы — vault 06 §5 и ADR-002 и ADR-007 (заметка 28).

Как читать столбец «Действие»:
- **(a) код верен, заметка 07 устарела.** Нужна правка vault, список в §3.
- **(b) миграция.** Forward-only миграция `V<n>__ddl_align_<svc>.sql` в `backend/<svc>/src/main/resources/db/migration/`.
- **=** совпадает.

Каждую миграцию (b) сначала прогнали на живой БД внутри `BEGIN … ROLLBACK`. Все CHECK, которые она добавляет, проходят на демо-данных,
удалённые колонки пусты (NULL или 0, ни entity, ни seed, ни тест их не читают).

## 0. Итог по категориям

Строки сверки (разделы 1–2): 110 расхождений и совпадений. Из них **(a)** 69, **(b)** 27, (a)+(b) 2 (тип оставлен, CHECK
или индекс добавлен), **=** 12.

Объекты в миграциях (b):

| Категория | Объектов | Где |
| :-- | --: | :-- |
| Индексы на FK-колонках (§10a.1) | 39 | inventory 25, logistic 6, rfq 3, users 2, integration 2, notification 1 |
| CHECK статусов и значений (§10a.2) | 14 | orders 5, rfq 4, integration 3, users 2 (regex capabilities) |
| CHECK сумм, окон, загрузки (§10a.3, §5) | 5 | orders 3, logistic 2 |
| Денежные колонки → NUMERIC(15,2)/(15,4) (§1) | 36 | inventory 19, logistic 10, orders 3, users 2, rfq 2 |
| Удалённые устаревшие колонки (§2) | 3 (+1 индекс) | users.companies |
| **Всего** | **97** | 7 миграций |

Сознательно без CHECK (a): 10 колонок. Это проекции чужих статусов (`order_shipments`, `order_invoices`, `order_facts`,
`payment_facts`, `catalog_products`, `seller_offers`) и журналы (`kyb_events.kind`, `master_product_history.kind`,
`invoice_documents.doc_kind`).

Миграции: users `V11`, orders `V13`, inventory `V9` (идёт out-of-order после сидов V9xx, в профиле `local` out-of-order включён),
logistic `V4`, notification `V2`, rfq `V903`, integration `V4` (out-of-order, как V3). Для billing и analytics миграции не нужны.

> **rfq `V903`.** На живой БД уже применены сиды `V900–V902`, а в профиле `local` rfq нет `out-of-order`. Миграцию `V2` Flyway validate
> отклонил бы (resolved migration not applied). На чистой БД без сидов `V903` идёт сразу после `V1`. Рекомендация лейну rfq: включить
> `spring.flyway.out-of-order: true` в `application-local.yaml`, как в inventory и integration. Эта миграция может остаться `V903`.

## 1. Общие таблицы (ADR-007, vault 06 §5, 07 §1.1)

| Схема | Объект | Заметка 07 / 06 | Факт | Действие |
| :-- | :-- | :-- | :-- | :-- |
| все 9 | `outbox_events` | `id, topic, message_key, event_type, payload, status, attempts, created_at, sent_at`; `VARCHAR(64)`; `ix_outbox_pending (created_at) WHERE PENDING` | commons `V0_1`: плюс `seq IDENTITY`, `aggregate_type`, `aggregate_id`, `tenant_id`, `last_error`; `VARCHAR(128)`; `CHECK status`; `ix_outbox_events_pending (seq) WHERE PENDING`, `ix_outbox_events_sent_at WHERE SENT` | (a) порядок relay по `seq`: `created_at` одинаков внутри транзакции. Добавлены CHECK и индекс очистки |
| все 9 | `processed_events` | PK `(event_id, consumer)`, `processed_at` | то же плюс `ix_processed_events_processed_at` (очистка через 30 дней) | = |
| все 9 | `shedlock` | `lock_until/locked_at TIMESTAMPTZ` | `TIMESTAMP` (commons `V0_3`) | (a) так требует `JdbcTemplateLockProvider.usingDbTime()` для PostgreSQL: время в UTC без зоны. Это DDL из документации ShedLock |
| orders, inventory, logistic, billing, analytics, rfq, integration | `idempotency_keys` | `key, principal, request_hash CHAR(64), response_status, response_body JSONB`, PK `(key, principal)` | `JdbcIdempotencyStore` создаёт таблицу лениво: `scope_hash` PK, `user_id`, `idem_key`, `http_method`, `path`, `request_hash`, `status`, `content_type`, `location`, `body BYTEA`, `expires_at` + индекс | (a) ключ включает метод и путь (повтор на другом эндпоинте не конфликтует), ответ хранится как сырые байты. Создаётся кодом commons, а не Flyway (README) |
| users, notification | `idempotency_keys` | users — есть в списке §1.1 | нет: Redis-хранилище, таблица не нужна, а при JDBC-режиме её создаст commons | (a) |

## 2. Схемы

### 2.1 `users` (заметка: `user_db`)

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| имя схемы | `user_db` (ADR-002 «сохраняет имя») | `users` | (a) |
| `companies.organization_type` | удалить (V9) | колонка осталась, везде NULL, + `idx_companies_org_type` | **(b)** `DROP COLUMN` + `DROP INDEX` |
| `companies.credit_limit`, `credit_used` | удалить, источник — `credit_limits` | остались, везде 0, не маппятся | **(b)** `DROP COLUMN` ×2 |
| `companies.capabilities` | `VARCHAR(16)[]` + `chk_caps` (подмножество) | `VARCHAR(64)` CSV, без CHECK; также `requested_capabilities` | (a) тип CSV (так маппит entity); **(b)** `chk_companies_capabilities`, `chk_companies_requested_capabilities` (regex подмножества `BUY,SELL,PLATFORM,CARRY`) |
| `companies.verified_by` | `UUID` | нет: решение хранится в `verification_cases.decided_by` | (a) |
| `companies.next_reverification_at` (§10b V10) | колонка | `reverify_at DATE` + `reverification_due_at` | (a) |
| `companies` KYB/риск | `kyb_tier, legal_form, krs, eu_trade, verified_at` | есть, а также `blocked*`, `buyer_tier/score`, `seller_score`, `bank_*`, `ksef`, `version` | (a) новые функции KYB, блокировки и риска (заметки 36, 37) |
| `company_locations.geocoded_by`, `chk_geo` | `geocoded_by`, CHECK `DELIVERY ⇒ lat/lng` | нет; типы `OFFICE/STORE/WAREHOUSE`, `DELIVERY` нет; `lat/lng double`; плюс `contact`, `receiving_window`, `lift_required`, `version` | (a) геокодер не реализован, CHECK без типа `DELIVERY` бессмыслен |
| `users.invited_by` | `UUID` | `VARCHAR(255)` (имя или e-mail пригласившего) | (a) |
| `users` прочее | — | `password_hash`, `roles`, `owner`, `warehouse_id`, `invite_token` (+ частичный UNIQUE), `last_login_at`, `version` | (a) |
| `credit_limits.credit_limit/credit_used` | `NUMERIC(15,2)` | `NUMERIC(14,2)` | **(b)** расширение |
| `document_access_log`, `registry_results` (§10b V10) | таблицы | нет: результаты реестров лежат в `verification_cases.registries_json` и `integration.registry_checks`; журнал доступа к документам не реализован | (a); журнал доступа — открытый пункт для vault (функция отсутствует) |
| `audit_entries`, `kyb_events`, `kyb_monitoring_checks` | нет | есть | (a) аудит и мониторинг KYB (заметка 37) |
| FK `company_documents.case_id`, `kyb_monitoring_checks.company_id` | индекс на каждой FK | нет | **(b)** `ix_company_documents_case`, `ix_kyb_monitoring_company` |
| `kyb_events.kind` | — | без CHECK | (a) открытый журнал типов событий (`SUBMITTED`, `BLOCKED`, `REVERIFICATION_REQUIRED`, …), а не статус |

### 2.2 `orders`

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| `order_items` | V7/V8: `offer_id, master_product_id, price_source, unit_cost_estimate_net, commission_*` | `order_lines` с этими полями (`unit_cost_estimate`, `category_id`, `gtin`, `line_no` UNIQUE) | (a) переименование |
| `consumed_events` | → `processed_events` | только `processed_events` | = |
| `orders` buyer/seller/source/rfq/доставка | V7: `buyer_company_id, seller_company_id, source, rfq_award_id UNIQUE, delivery_quote_id, delivery_price_net, delivery_window_from/to` | есть; `ux_orders_rfq_award` частичный UNIQUE; `order_number` UNIQUE | = |
| `orders.risk_flags`, `risk_review_decision` (§10b V8) | колонки | `risk_review BOOLEAN` + таблица `risk_reviews` (очередь решений) | (a) |
| `orders.status` | CHECK (§10a.2) | без CHECK | **(b)** `chk_orders_status` (`OrderStatus`, 13 значений) |
| `order_status_history.from_status/to_status` | CHECK | нет | **(b)** `chk_order_status_history_statuses` |
| `order_saga.step` | ADR-008 | без CHECK | **(b)** `chk_order_saga_step` (`SagaStep`) |
| `disputes.status` | CHECK | нет | **(b)** `chk_disputes_status` |
| `risk_reviews.status` | — | нет | **(b)** `chk_risk_reviews_status` |
| `orders` суммы, окно | §10a.3 `CHECK (>= 0)` | только `chk_orders_paid` | **(b)** `chk_orders_amounts`, `chk_orders_delivery_window`, `chk_order_lines_amounts` |
| `order_lines.unit_price_net`, `price_agreements.agreed_price_net` | `NUMERIC(15,2)` | `NUMERIC(12,2)` | **(b)** расширение |
| `order_lines.unit_cost_estimate` | `NUMERIC(15,4)` | `NUMERIC(12,4)` | **(b)** расширение |
| `order_shipments.status`, `order_invoices.kind/status` | — | без CHECK | (a) проекции статусов logistic и billing; CHECK отправил бы новое значение апстрима в DLT |
| `company_directory`, `delivery_quotes`, `dispute_messages`, `order_allocations`, `order_invoices`, `risk_reviews` | нет | есть | (a) сорсинг (39), проекции счетов и компаний, переписка по спорам, риск (36) |
| `company_risk` (§10b V8) | проекция | есть, CHECK tier | = |
| FK-индексы | §10a.1 | все FK покрыты | = |

### 2.3 `inventory`

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| `products` → `offers` (V7) | RENAME, `seller_sku`, `master_product_id`, MOQ, кратность | `offers` (`sku` UNIQUE `(seller, sku)`, `moq`, `multiple`, `batch_policy`, `price_source`) | (a) |
| `brands`, `manufacturers` | таблицы | нет: `master_products.brand` строкой + `brand_aliases` | (a) |
| `product_dimensions`, `product_packaging` | таблицы | колонки веса и габаритов в `offers` и `master_products` | (a) |
| `storage_zones` | таблица | `zone_id VARCHAR` в партиях и инвентаризации | (a) |
| `stock_items` (V6/V8) | партии `quantity_on_hand/reserved/blocked`, `version` | `batches` (`on_hand`, `reserved`, `blocked`, `ck_batches_qty`, `unit_cost`) | (a) |
| `stock_reservations` + `stock_reservation_lines` | заголовок и строки; UNIQUE `order_id` для `kind = ORDER` | `reservations` UNIQUE `(order_id, seller_company_id)` + `reservation_lines`; перемещения без резерва | (a) у заказа несколько продавцов |
| `stock_movements` | журнал | `batch_movements` | (a) |
| `catalog_audit` | таблица | `master_product_history` | (a) |
| `price_tiers`, `price_list_entries`, `price_list_assignments` | таблицы | `price_list_items`; назначения — `price_lists.buyers`; договорные цены — `price_contracts*` | (a) |
| `landed_cost_charges`, `offer_cost_cache` | таблицы | `stock_documents.costs` (JSON-текст), `offers.unit_cost` | (a) |
| `demand_stats`, `v_stock_levels` | таблица и представление | нет; пороги — таблица `stock_levels` | (a); `demand_stats` — открытый пункт vault (ребалансировка считается без накопленной статистики) |
| `stock_documents` UNIQUE | `(warehouse_id, number)` | `(owner_company_id, number)` | (a) строже: номер уникален по всем складам владельца |
| `master_products.gtin` UNIQUE | UNIQUE | частичный UNIQUE по живым статусам | (a) у слитых дублей GTIN может повторяться |
| лишние таблицы | нет | `dock_bookings`, `dock_plans`, `dock_units`, `dock_foreign_scans`, `fulfilment_orders/lines/order_refs`, `handling_units`, `duplicate_pairs`, `offer_margin_overrides`, `offer_price_history`, `price_contracts/lines/history`, `pricing_buyers`, `rebalance_settings`, `reservation_consumptions`, `seller_profiles`, `document_counters` | (a) погрузка (38), комплектация, модерация (33), прибыль (35), проекции |
| FK без индекса (25) | §10a.1 | `master_products.merged_into_id`, `stock_levels.warehouse_id`, `stock_documents.warehouse_id/target_warehouse_id`, `stocktakes.warehouse_id/document_id`, `stock_transfers.from/to_warehouse_id/offer_id`, `stock_transfer_lines.source/dest_batch_id`, `rebalance_proposals.from/to_warehouse_id/offer_id/transfer_id`, `fulfilment_orders.warehouse_id`, `fulfilment_lines.offer_id/batch_id`, `product_proposals.category_id/offer_id/resulting_master_id`, `duplicate_pairs.product_a/b_id/category_id`, `reservation_consumptions.reservation_id` | **(b)** 25 индексов (на nullable-колонках — частичные `WHERE … IS NOT NULL`) |
| денежные колонки (19) | `NUMERIC(15,2)`, единичная цена и себестоимость — `(15,4)` | `NUMERIC(14,2)` / `(14,4)` в `offers`, `offer_price_history`, `offer_margin_overrides`, `markup_rules`, `price_list_items`, `price_contract_lines`, `batches` ×2, `batch_movements`, `stock_documents`, `stock_document_lines` ×4, `stock_transfers` ×2, `stocktakes`, `stocktake_lines` | **(b)** расширение (масштаб не меняется) |
| `master_product_history.kind` | — | без CHECK | (a) журнал |

### 2.4 `logistic` (заметка: `logistics`, §5 — полный DDL)

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| имя схемы | `logistics` | `logistic` | (a) |
| `carriers` | одна запись (платформа) | нет: `carrier_company_id` в каждой таблице | (a) ADR-006 |
| `depots` | `lat/lon NUMERIC(9,6)`, `open_from/open_to`, `active` | `lat/lng double`, `code` UNIQUE `(carrier, code)`, `address`, `carrier_company_id` | (a) |
| `vehicle_types` | `vehicle_class` (+`CONTAINER`), `inner_*_mm`, `euro_pallets`, `gh_profile`, `cost_per_km NUMERIC(8,4)`, `weight/volume_factor`, `active` | `plan_class` (VAN/TRUCK/SEMI), `length/width/height_mm`, `pallets`, `profile`, `rate_per_km/hour NUMERIC(10,2)`, `seal_required`, `optional`, `sort_order`; CHECK >0 | (a) контейнер не планируется |
| `vehicles` | `vehicle_type_code` FK, `depot_id` FK, `has_tail_lift`, `version`; удалить `max_weight_kg/max_volume_m3` | `type_code` FK, `depot_code` строкой, `status` CHECK, `last_lat/lng/speed/signal_at`; legacy-колонок нет | (a); **(b)** `ix_vehicles_type` |
| `drivers.depot_id` | FK на `depots` | `depot_code`, `slug`/`email`/`user_id` UNIQUE, `status` CHECK | (a) |
| `pickup_points` | `name`, `pickup_windows JSONB`, `has_dock`, `source_version` | `code`, `company_name`, `address`, `window_from/to TIME`, `service_time_min`, `dock_count`, `auto_ready` | (a) |
| `product_load_profiles` | `levels JSONB`, `stackable`, `max_stack_layers`, `this_side_up`, `fragile`, `source_version` | `packaging TEXT` (JSON со всеми уровнями и флагами) | (a) |
| `delivery_quotes` | `requested_by`, `pickup_warehouse_id`, `depot_id`, `drop_*`, `load_*`, `s_hat`, `matrix_source`; `ix_quotes_valid` | `depot_code`, `km`, `minutes`, `breakdown`; индекса по `valid_until` нет | (a) нет job'а очистки квот (QuoteCleanup), индекс никто не читает |
| `delivery_quotes` суммы | `NUMERIC(15,2)` | `NUMERIC(12,2)` | **(b)** расширение |
| `shipments` модель | `order_id UNIQUE`, FK `pickup_warehouse_id → pickup_points`, `drop_*`, `delivery_date`, `load_kg/ep10/dm3`, `price_net`, `route_sheet_id` | частичный UNIQUE `(order_id, warehouse_id) WHERE kind = ORDER`, `warehouse_id` без FK, `dropoff_*`, `pool_date`, `weight_kg/volume_m3/floor_units/ldm/hu_count`, `delivery_price_net`, `trip_id` FK, `kind` ORDER/TRANSFER, `risk`, `number` UNIQUE | (a) заказ делится по складам (39). FK на проекцию нарушил бы порядок событий |
| `shipments.quote_id` FK | FK на `delivery_quotes` | без FK | (a) квота — кэш, создаётся до заказа; FK заблокировал бы её очистку |
| `ix_shipments_pool` | `(delivery_date) WHERE READY_FOR_PLANNING` | `(carrier_company_id, pool_date) WHERE READY_FOR_PLANNING` | = (с поправкой на модель) |
| `chk_shipment_status` | CHECK | `shipments_status_check` | = |
| `chk_window`, `chk_load` | CHECK | нет | **(b)** `chk_shipments_window`, `chk_shipments_load` |
| `shipments` суммы | `NUMERIC(15,2)` | `NUMERIC(12,2)` ×4 | **(b)** расширение |
| `shipment_handling_units` | `hu_type`, `max_stack`, `content JSONB`, `weight NUMERIC(10,3)` | `kind` CHECK, `seq`, `sscc` UNIQUE, `locked`, `weight double`; содержимое — `shipments.lines` | (a) |
| `planning_runs` | `id UUID`, `depot_id` FK, `trigger`, savings/km/co2, `approved_by/at`; `ix_runs_shat WHERE APPROVED` | `id BIGINT`, `carrier_company_id`, `trigger_kind` CHECK, `naive_*`, `plan_*`, `decided_at`, `reject_*`, `version`; индекса по APPROVED нет | (a) ŝ по истории прогонов не считается, запроса нет |
| `planning_runs` суммы | `NUMERIC(15,2)` | `NUMERIC(12,2)` ×2 | **(b)** расширение |
| `route_sheets` | `planning_run_id` FK, `geometry`, `peak_fill JSONB`, `co2_kg`, `version`, `driver_id` NULL | `trips` (`run_id` FK, `vehicle_type_code` FK, `peak_weight_kg/ldm`, `planned/actual_*`, `version`, `driver_id` NULL, рабочее время) | (a) |
| `ix_route_sheets_vehicle_date`, `ix_route_sheets_run` | индексы | `ix_trips_run` есть, по `(vehicle_id, date)` нет | **(b)** `ix_trips_vehicle_date` |
| FK `trips.driver_id`, `trips.vehicle_type_code`, `shipments.planning_run_id`, `dock_slots.trip_id` | индекс | нет | **(b)** `ix_trips_driver`, `ix_trips_vehicle_type`, `ix_shipments_run`, `ix_dock_slots_trip` |
| `trips` суммы | `NUMERIC(15,2)` | `NUMERIC(12,2)` ×2 | **(b)** расширение |
| `route_stops` (бывш. `delivery_stops`) | `stop_type`, `shipment_id` FK, `eta TIMESTAMPTZ`, `service_min`, `load_after` | `trip_stops` (`kind` CHECK, `shipment_ids TEXT`, `eta VARCHAR(5)`, `pod`, пломба, сканы, UNIQUE `(trip_id, seq)` deferrable) | (a) остановка обслуживает несколько отправок |
| `proofs_of_delivery` | таблица (подпись `BYTEA`) | `trip_stops.pod` (JSON) | (a) |
| `vehicle_positions` | история позиций, очистка через 30 дней | нет: последняя позиция в `vehicles.last_*` | (a); история треков — открытый пункт vault |
| `distance_cache` | `VARCHAR(16)` geohash, `INT` метры/секунды | `VARCHAR(12)`, `double` | (a) |
| §10b V4 `load_plans`, `load_plan_items`, `transfer_quotes`, `document_sequences` | таблицы | план погрузки считается на лету; `number_sequences`; квоты перемещений — в `delivery_quotes` | (a) |
| лишние таблицы | — | `dock_slots`, `transport_documents`, `driver_actions`, `planning_params`, `number_sequences` | (a) заметка 38 |
| координаты/км | `NUMERIC(9,6)` / `NUMERIC(10,2)` | `double precision` | (a) геометрия для jsprit и GraphHopper в `double`; точности хватает, entity маппит `double` |

### 2.5 `billing`

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| `invoices` | `kind` (+COMMISSION), `issuer_company_id`, `paid_amount`, `version`, снимки реквизитов, `period`, `transfer_id`; UNIQUE `(issuer, number)` | всё есть + `CORRECTION`, `chk_invoice_paid`, частичные UNIQUE по заказу, комиссии, перемещению | = |
| `credit_notes` | таблица | корректирующие фактуры `kind = CORRECTION` (`corrects_invoice_id`) | (a) |
| `invoice_sequences` | `(issuer, kind, year)` | `(issuer_company_id, series, period)` | (a) нумерация по серии и месяцу |
| `payments`, `payment_events`, `invoice_documents`, `commission_accruals` | таблицы | есть, CHECK статусов, FK-индексы | = |
| `invoice_documents.doc_kind` | — | без CHECK (часть PK, только `PDF`) | (a) |
| лишние таблицы | — | `order_payments`, `refunds`, `bank_transfers`, `commission_categories`, `commission_rate_changes`, `company_profiles` | (a) |

### 2.6 `notification` (заметка: `notifications`)

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| имя схемы | `notifications` | `notification` | (a) |
| `user_notification_settings` | таблица | `notification_preferences` | (a) |
| `recipients`, `email_outbox`, UNIQUE `(source_event_id, user_id)` | V2 | есть (`uq_notification_event_recipient`) | = |
| FK `email_outbox.notification_id` | индекс | нет | **(b)** `ix_email_outbox_notification` |

### 2.7 `analytics`

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| `order_facts`, `stock_facts`, `payment_facts`, `shipment_facts`, `trip_facts`, `planning_run_facts`, `rfq_facts`, `profit_facts`, `platform_revenue_facts` | V1–V3 | есть, `tenant_id` удалён | = |
| `kpi_snapshots` | таблица | нет: KPI считаются запросом по фактам | (a) |
| `company_risk_scores`, `seller_reliability_scores` | таблицы | одна `risk_scores` (buyer и seller) | (a) |
| лишние | — | `batch_cost_dim`, `company_dim`, `order_line_facts`, `profit_cost_entries`, `profit_order_stage`, `profit_shipment_costs` | (a) |
| `order_facts.status`, `payment_facts.kind` | — | без CHECK | (a) проекции чужих статусов |

### 2.8 `rfq`

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| `requests`, `rfq_items → rfq_lines`, `bid_items → bid_lines`, `bid_delivery_quotes`, `counter_offers`, `award_lines` | реляционные таблицы (ADR-034) | агрегаты как документы: `rfqs.doc`, `bids.doc`, `counters.doc`, `awards.doc` (JSONB) + `bid_revisions`, `rfq_numbers`, проекции `companies`, `catalog_products`, `seller_offers` | (a) |
| UNIQUE `awards (rfq_id, seller, delivery_location_id)` активные | §10a.4 | невыразимо: строки в JSONB. Есть `awards.order_id` UNIQUE и `orders.rfq_award_id` UNIQUE | (a) |
| `rfqs/bids/counters/awards.status` | CHECK | нет | **(b)** `chk_rfqs_status`, `chk_bids_status`, `chk_counters_status`, `chk_awards_status` |
| FK `counters.rfq_id`, `counters.bid_id`, `awards.bid_id` | индекс | нет | **(b)** `idx_counters_rfq`, `idx_counters_bid`, `idx_awards_bid` |
| `seller_offers.net_price/unit_cost` | `(15,2)/(15,4)` | `(14,2)/(14,4)` | **(b)** расширение |
| `catalog_products.status`, `seller_offers.status` | — | без CHECK | (a) проекции inventory |

### 2.9 `integration`

| Объект | Заметка 07 | Факт | Действие |
| :-- | :-- | :-- | :-- |
| `edi_messages`, `webhook_subscriptions` (as-is) | прототип | нет; `webhooks` | (a) |
| `connections`, `mapping_profiles`, `import_job_rows`, `external_refs`, `registry_checks`, `registry_cache` | V2/V3 | есть, CHECK статусов | = |
| `outbound_deliveries` UNIQUE `(subscription_id, event_id)` | таблица | `webhook_deliveries`, частичный UNIQUE `(webhook_id, event_id) WHERE resend_of IS NULL AND NOT test` | (a) повторная отправка и тест — отдельные строки |
| `export_jobs`, `order_parties` | нет | есть | (a) |
| `import_jobs.kind`, `export_jobs.kind/status` | CHECK | нет | **(b)** `ck_import_jobs_kind`, `ck_export_jobs_kind`, `ck_export_jobs_status`; `V5__import_price_location.sql` расширяет `ck_import_jobs_kind` значениями `PRICE`, `LOCATION` (§5.3) |
| FK `import_jobs.connection_id`, `webhook_deliveries.webhook_id` | индекс | только частичные индексы, FK не покрывают | **(b)** `ix_import_jobs_connection`, `ix_deliveries_webhook` |

## 3. Что обновить в vault (заметка 07)

1. §1.2: реальные имена схем `users`, `logistic`, `notification`. Версии as-is: users V1–V11, orders V1–V13, inventory V1–V9
   (+ сиды V900–V909), logistic V1–V4, billing V1, notification V1–V2, analytics V1–V2, rfq V1, V903, integration V1–V4.
2. §1.1: DDL `outbox_events` из commons `V0_1` (`seq`, `aggregate_*`, `tenant_id`, `last_error`, индекс по `seq`). `shedlock` —
   `TIMESTAMP` (ShedLock `usingDbTime`). `idempotency_keys` — схема `JdbcIdempotencyStore`, создаётся кодом, при Redis её нет.
3. §2: `capabilities` — CSV `VARCHAR(64)` + regex-CHECK. `organization_type` и `credit_*` удалены в V11. Без `verified_by`,
   `geocoded_by`, `chk_geo`. `invited_by` — строка. KYB-таблицы `kyb_events`, `kyb_monitoring_checks`, `audit_entries`.
4. §3, §4, §6–§10: заменить перечни таблиц фактическими (раздел 2 выше), отметить денормализацию (JSON-текст в inventory и logistic,
   документы JSONB в rfq).
5. §5: переписать DDL logistics под модель `trips` / `trip_stops` / `shipments(kind, pool_date, floor_units, ldm)` / `dock_slots` /
   `transport_documents`, `carrier_company_id` вместо `carriers` и `depot_id`, координаты `double`.
6. §10a.4: ключи `stock_documents (owner_company_id, number)`, `reservations (order_id, seller_company_id)`, частичный UNIQUE
   `master_products.gtin`, `webhook_deliveries (webhook_id, event_id)`. Ключ наград RFQ проверяет приложение.
7. Открытые функции (таблиц нет, потому что нет кода): `vehicle_positions` (история треков), `document_access_log`, `demand_stats`,
   `kpi_snapshots`, job очистки квот (`ix_quotes_valid`).

## 4. Проверка

- Все 7 миграций прогнаны на живой БД в `BEGIN … ROLLBACK` до коммита файлов: ошибок нет.
- `./gradlew test` (Testcontainers, чистая БД) по очереди в users, orders, inventory, logistic, notification, rfq, integration.
- Перезапуск `backend/scripts/dev-up.sh <svc>` по одному; в `<svc>.flyway_schema_history` новая версия с `success = t`.
