# WS-7 «Внешние перевозчики» — дизайн

Дата: 14.12.2026. Основа: `dev@e6103ad0` (WS-0b и WS-9 влиты), ветка `feat/ws7-carriers`. Мастер-промпт §5 WS-7: «Интерфейс
перевозчика + настоящая интеграция с песочницей InPost ShipX (создание отправления, этикетка, статус) + Fake для тестов.
Курьер — третий способ доставки наравне с парком платформы и парком партнёра» (пробел G8). Опирается на WS-0 (модуль
`COURIERS`, цена за этикетку), WS-2 (прямые продажи), WS-6 (доставка своим парком, «dostawa własna», изоляция).
Решения исполнителя помечены **Решение** и собраны в §9.

## 1. Что проверено по документации InPost (14.12.2026)
Источник: `dokumentacja-inpost.atlassian.net` — «InPost Integration FAQ» (451903492), «Creating a shipment in simplified
mode» (18153501), «Shipment cancellation» (18153504), «Statuses» (18153478). Подтверждено:
песочница `https://sandbox-api-shipx-pl.easypack24.net` (аккаунт в `sandbox-manager.paczkomaty.pl`); авторизация `Authorization:
Bearer <token>` и числовой Organization ID; `POST /v1/organizations/{id}/shipments` асинхронный: ответ со `status: created`,
`tracking_number: null`, номер приходит позже — опрос `GET /v1/shipments/{id}` до `confirmed`; этикетка
`GET /v1/shipments/{id}/label?format=pdf|zpl|epl`; отмена `DELETE /v1/shipments/{id}` (204; только `created`/`offers_prepared`,
иначе `invalid_action`); услуги `inpost_locker_standard` (тело: `receiver{first_name,last_name,email,phone}`,
`parcels{template}`, `custom_attributes{target_point, sending_method}`) и `inpost_courier_standard` (`receiver.address{street,
building_number,city,post_code,country_code}`, `parcels[]{dimensions mm, weight kg}`); трекинг в песочнице отключён, ответы
медленнее 2 с. **Не подтверждено документом:** шаблоны Paczkomat названы там `small`/`medium`/`large` (не A/B/C) — маппинг
A=small, B=medium, C=large принят по общеизвестным размерам ячеек (8/19/41 × 38 × 64 см); точное поведение пустого тела
ответа песочницы взято из задания, а не из документации; реальный вызов песочницы не выполнялся (нет токена).

## 2. Порт и адаптеры
`CarrierPort` (пакет `logistic.courier`): `createShipment`, `getStatus`, `getLabel(format)`, `cancel`; ошибки — `CarrierException`
с видами `UNAVAILABLE | TIMEOUT | REJECTED | EMPTY_RESPONSE | NOT_READY`. Адаптеры: `InPostShipXCarrier` (java.net.http,
таймауты подключения 5 с и запроса 20 с, пустой 2xx-ответ — ошибка, GET повторяется один раз, POST не повторяется во избежание
дубля, токен никогда не попадает в сообщения и `toString`) и `FakeCarrier` (состояние в таблице `fake_carrier_parcels`;
номер отслеживания появляется после `confirm-delay`, как у ShipX; дальнейшие шаги — вручную через `simulate`).
Живой режим только при обеих переменных `INPOST_SHIPX_TOKEN` и `INPOST_SHIPX_ORGANIZATION_ID`; иначе Fake. Новые посылки идут
через активного перевозчика, существующие — через того, с которым созданы.

## 3. Статусы
`CourierStatus`: CREATED, LABEL_READY, IN_TRANSIT, OUT_FOR_DELIVERY, READY_FOR_PICKUP, DELIVERED, RETURNED, CANCELLED, FAILED.
Маппинг ShipX: created/offers_prepared/offer_selected → CREATED; confirmed → LABEL_READY; dispatched_/collected_/taken_/adopted_/
sent_* → IN_TRANSIT; out_for_delivery; ready_to_pickup/avizo → READY_FOR_PICKUP; delivered; returned_to_sender → RETURNED;
canceled. Неизвестные (`undelivered_*`, `rejected_by_receiver`) сохраняются как сырой статус, статус платформы не меняется.
Движение только вперёд, конечные статусы неизменны. Опрос: шедулер `CourierPoller` под ShedLock, не более 20 посылок за
прогон, у каждой `next_poll_at` с экспоненциальной задержкой 30 с … 30 мин, сброс при изменении, остановка после 40 неизменных
ответов или в конечном статусе; ручное «Odśwież» перезапускает опрос.

## 4. Курьер как третий способ доставки
Посылка — отдельный агрегат `courier_shipments` (не строка `shipments`), поэтому пул, VRP и консолидация её не видят по
построению. Источники: `ORDER` (рыночный заказ в «dostawie własnej»: отгрузка продавца со статусом READY_FOR_PLANNING; она
переходит в PLANNED без рейса, выходит из пула, при IN_TRANSIT публикует `ShipmentPickedUp`, при DELIVERED — `ShipmentDelivered`
(сага заказа доводит заказ до DELIVERED), при возврате — `ShipmentDeliveryFailed`, при отмене возвращается в пул),
`SALES_ORDER` (прямая продажа: ссылка на заказ продавца, без отгрузки и без TRANSPORT) и `MANUAL`. Покупатель видит статус
заказа через `GET /courier/orders/{orderId}` (без данных получателя и без этикетки).

## 5. Модуль «Kurierzy» и цена
Создание и этикетка требуют модуль `COURIERS` (402 `MODULE_NOT_ENABLED`, проверка по локальной проекции
`company_entitlements`); история читается и после отключения. Цена за этикетку — `logistics.courier.price-per-label`
(по умолчанию 2,50 zł нетто). Первая успешная выдача этикетки записывает строку `courier_label_charges` (UNIQUE по посылке,
повторная загрузка бесплатна); `GET /usage` даёт число и сумму за месяц. Списание денег — WS-8. В `users` модуль включён
(`available: true`); демо-компания Mega-Trade получает `COURIERS` сидом.

## 6. API (`/api/v1/logistics/courier`)
`GET /config`, `GET|POST /shipments`, `GET /shipments/{id}`, `POST …/refresh|cancel|simulate`, `GET …/label?format=`, `GET /usage`,
`GET /orders/{orderId}`. Роли продавца: COMPANY_ADMIN, SALES_MANAGER, WAREHOUSE_OPERATOR/SUPERVISOR, FLEET_MANAGER. Коды ошибок:
`COURIER_PROVIDER_UNAVAILABLE` 502, `COURIER_PROVIDER_TIMEOUT` 504, `COURIER_PROVIDER_REJECTED` 422, `COURIER_LABEL_NOT_READY` 409,
`COURIER_INVALID_STATE` 409, `COURIER_SOURCE_INVALID` 422, `COURIER_ALREADY_EXISTS` 409, `COURIER_SIMULATION_UNAVAILABLE` 409,
`COURIER_PARAM_INVALID` 422.

## 7. Безопасность
Компания только из токена; чужая посылка и чужая отгрузка — 404; покупатель и посторонние не получают этикетку; этикетка с
`Cache-Control: no-store`, `nosniff`. Вход строго ограничен: вес — целое число граммов 100…25 000 (никакого неограниченного
BigDecimal), размеры A/B/C, перечисления, длины, регулярные выражения (телефон, индекс NN-NNN, код пункта), запрет
управляющих символов; id отправления у перевозчика проверяется на цифры до подстановки в URL. Секреты только из окружения.

## 8. Тесты
Модульные: маппинг статусов, сервис со сценарным перевозчиком (ветки ошибок, backoff). Контрактные WireMock: создание
(Paczkomat и курьер), асинхронный номер, PDF-этикетка, пустое тело, таймаут, 4xx/5xx, отмена. Интеграционные на PostgreSQL
(`CourierIT`): жизненный цикл, этикетка и единственное начисление, модуль, изоляция, отгрузка рынка и события саги, валидация,
шедулер. `liveTest` с тегом `live` (пропускается без переменных). E2E `real-backend-e20-courier.spec.ts` на Fake.

## 9. Решения исполнителя
1. Курьер — отдельный агрегат, а не режим отгрузки: гарантирует изоляцию от планирования.
2. Выбор курьера — действие продавца над отгрузкой «dostawy własnej» (рынок) или над заказом продажи; на витрине покупателя
   отдельного режима «курьер» с ценой нет (в бэклог: котировка курьера в корзине).
3. Рыночный заказ через курьера требует TRANSPORT продавца (отгрузка «dostawy własnej» существует только у него); прямая
   продажа и ручная посылка требуют только COURIERS.
4. Синхронизации статуса прямой продажи в `sales_orders.delivery_status` нет (в бэклог); продавец видит посылки на карточке заказа.
5. Размеры A/B/C → small/medium/large; вес в граммах.
6. Курьерская доставка считается «в окно» (`withinWindow = true`) и «полной»: окна покупателя к ней не применимы.
7. Начисление за этикетку — при первой успешной выдаче, не при создании.
8. Неудачное создание оставляет строку FAILED (история), отгрузка возвращается в пул.
9. Симуляция перевозчика — эндпойнт только для Fake; для InPost 409.
