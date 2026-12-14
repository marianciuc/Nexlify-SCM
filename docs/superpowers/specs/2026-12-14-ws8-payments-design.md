# WS-8 «Платежи» — дизайн

Дата: 14.12.2026. Основа: `dev@fff82239` (WS-0b, WS-9, WS-7 влиты), ветка `feat/ws8-payments`. Пробелы G9/G10 мастер-промпта:
Stripe Connect для продавцов, оплата подписки WS-0, «kup teraz, zapłać później». Решения исполнителя помечены **Решение**, итог — §9.

## 1. Что уже есть (проверено в коде, не переписывается)
`billing` уже содержит Stripe Checkout (payment mode) для оплаты заказа: порт `PaymentGateway` (`StripePaymentGateway` на
официальном `stripe-java 34.2.0` и `FakePaymentGateway`), выбор `billing.payments.gateway=auto|stripe|fake` (auto = Stripe при
`STRIPE_SECRET_KEY`; Fake только при `allow-fake=true`), вебхук `POST /api/v1/billing/webhooks/stripe` с проверкой подписи и
дедупликацией `payment_events`, `RefundService` (Stripe-возвраты/ручные), `Settlement`, прогноз выплат в `SellerFinanceService`
(пятница после недели, «projection»). Методы: card, p24 (+BLIK), transfer. **Решение:** это и есть MOCK/LIVE-переключатель WS-8, нового
не вводится; Fake — режим MOCK (стенд и E2E детерминированы), Stripe — LIVE.

## 2. Stripe Connect (separate charges and transfers)
- **Порт.** `PaymentGateway` расширен: `createConnectedAccount`, `createAccountLink`, `retrieveAccount`, `createTransfer`,
  `reverseTransfer`, `createSubscriptionCheckout`, `cancelSubscription`. Типы результатов — records в `payment.gateway`.
- **Платёж.** Остаётся Checkout Session (hosted) на платформе в PLN: она создаёт PaymentIntent, в который WS-8 добавляет
  `transfer_group = order-<orderId>`. **Решение:** не заменять Checkout на «сырой» PaymentIntent — готовый UI/возвраты/вебхуки
  сохраняются, а PaymentIntent с `transfer_group` создаётся самим Checkout (`payment_intent_data.transfer_group`). Методы: card;
  p24 → P24 + BLIK. Сумма — целые гроши (`Amounts.toMinor`).
- **Мульти-продавец.** Корзина с несколькими продавцами уже расщепляется на заказы (один продавец на заказ): у каждого заказа свой
  `transfer_group` и своя оплата — переводы идут каждому продавцу отдельно.
- **Переводы.** При проводке STRIPE-платежа по GOODS-фактуре продавца (не платформы) `Settlement` публикует Spring-событие
  `PaymentSettled`; `connect.TransferService` пишет строку `seller_transfers` PENDING: сумма = платёж − доля комиссии
  (`commissionNet × платёж / gross`, как в прежнем прогнозе, `CommissionShare`). Отправка (`dispatch`) — после коммита,
  планировщиком (ShedLock, 1 мин) и при `account.updated`. Идемпотентность `transfer-<id>`; `source_transaction` = charge
  платежа (перевод разрешён до доступности средств). Если у продавца нет готового аккаунта — остаётся PENDING
  (`ACCOUNT_NOT_READY`), выплата «PLANNED» в UI. Ошибка Stripe → `attempts++`, `FAILED` при постоянной ошибке (InvalidRequest).
- **Онбординг.** `connected_accounts` (company_id → acct). Express (`type=express`, страна PL, `transfers` capability),
  Account Link (`account_onboarding`), статус из `account.updated` и `POST …/account/refresh`. Статусы: NOT_CREATED, PENDING,
  RESTRICTED, ACTIVE. Fake: аккаунт `acct_fake_…`, ссылка ведёт на страницу фронта, `POST …/account/simulate` завершает онбординг.
- **Возврат.** Полный/частичный возврат Stripe-платежа (`RefundService.complete`) публикует `PaymentRefunded` →
  `TransferService` ставит `reverse_pending` пропорционально и `dispatch` делает `Transfer Reversal`. **Не покрыто:** диспуты/
  chargeback (у P24 их нет; карточные диспуты — ручной SCR-608), возврат при FAILED-переводе, возврат банковских платежей.
- **Вебхук.** Тот же путь `POST /api/v1/billing/webhooks/stripe`; секреты `STRIPE_WEBHOOK_SECRET` и (для событий подключённых
  аккаунтов, у Stripe это отдельный endpoint) `STRIPE_CONNECT_WEBHOOK_SECRET`; подпись проверяется против обоих. Новые события:
  `account.updated`, `payout.created|paid|failed|canceled|updated`, `transfer.*` (игнор), события подписок (§3). Идемпотентность —
  `payment_events` (PK = event id) в одной транзакции с эффектом; неизвестные события — 200 IGNORED; без/с неверной подписью — 400.
  **Решение:** обработчики подключаются как `WebhookEventHandler` (порт в `payment`), чтобы `payment` не зависел от `connect`
  (ArchUnit без новых циклов). Gateway: публичный маршрут сужен с префикса `/api/v1/billing/webhooks/` до точного пути.
- **Выплаты продавца.** `seller_payouts` из `payout.*` (Connect). `SellerFinanceService.payouts` теперь: реальные переводы
  (PAID — перевод проведён; PLANNED — ждёт аккаунт/отправки; FAILED) + банковские выплаты Stripe; **прогноз сохранён только** для
  STRIPE-платежей без строки перевода (данные до WS-8/сид); банковские переводы покупателя в прогноз не входят (деньги сразу
  у продавца). Поле `source` (STRIPE_TRANSFER | FINANCING | FORECAST) добавлено в `SellerPayout`.

## 3. Оплата подписки WS-0
users владеет планами, billing — провайдером. **Решение:** `POST /api/v1/companies/me/subscription/checkout {plan,modules}` (users,
COMPANY_ADMIN) проверяет доступность/downgrade-guard, считает цену (цена плана из каталога) и вызывает billing
`POST /api/v1/internal/billing/subscription-checkouts` (SYSTEM_INTERNAL), который создаёт Stripe Checkout в режиме **subscription**
(`price_data` PLN, ежемесячно, только карта: BLIK/P24 не поддерживают подписки) или Fake. Активация — только по событию
(`checkout.session.completed` с `payment_status=paid` либо `invoice.paid`): billing вызывает users
`POST /api/v1/internal/users/subscriptions/{companyId}/activate` (идемпотентно, `payment_ref`), который применяет
`SubscriptionService.change`. Редирект-возврат ничего не активирует. Неуспех продления (`invoice.payment_failed`) → `PAST_DUE`
(виден в UI), план **не** снимается автоматически: модель WS-0 блокирует понижение при превышении лимитов (PLAN_DOWNGRADE_BLOCKED);
окончательная отмена (`customer.subscription.deleted`) → попытка обычного (не override) понижения до START, при блокировке план
сохраняется, статус CANCELED для оператора. `PUT /subscription` остаётся для понижений и бесплатных смен; повышение плана через
PUT запрещается только при `nexlify.plans.upgrade-requires-payment=true` (**по умолчанию false**, чтобы регрессионные E2E, которые
повышают план PUT-ом, не менялись; включается на проде при LIVE) — 402 `PLAN_PAYMENT_REQUIRED`.

## 4. Партнёр финансирования (СИМУЛЯЦИЯ)
**Реального партнёра не существует.** `FinancingPartnerPort` + `SimulatedFinancingPartner` (детерминированный, без сети).
- Лимит покупателя: по тиру кредитного профиля (vault 36, `BuyerCreditScorer`): A 100 000, B 50 000, C 20 000, D 0 zł минус
  открытые договоры; просроченный договор блокирует новые. Условия 14 или 30 дней; комиссия партнёра — `billing.financing.fee-pct-14`
  (1.50 %) / `fee-pct-30` (2.50 %) от суммы заказа, платит продавец.
- Договор `financing_agreements` ACTIVE → REPAID | OVERDUE (→ REPAID). При выдаче партнёр «сразу платит продавцу»: на GOODS и
  TRANSPORT фактуры заказа проводятся платежи метода `FINANCING` (заказ идёт дальше по саге как оплаченный), продавцу создаётся
  строка `seller_transfers` kind=FINANCING статус PAID на сумму `GOODS − комиссия − комиссия партнёра`.
- Просрочка: задача `FinancingJobs` (ShedLock, ежедневно 08:30) ACTIVE с `due_at < now` → OVERDUE; тест-хук
  `POST /api/v1/billing/financing/jobs/overdue?asOf=` (PLATFORM_ADMIN/FINANCE_OFFICER, только при
  `billing.financing.test-hooks=true`, профиль local) — сдвиг времени для E2E.
- Погашение: `POST …/agreements/{id}/repay` — симулировано (партнёр нереален, платить некому): статус REPAID. Через провайдера
  не делается — честное ограничение. Видно: продавцу в «Finanse» (выплата + колонка источник), покупателю на странице заказа/оплаты.
- Модуль `DEFERRED_PAYMENT` каталога остаётся `available:false` — гейтинг по модулю продавца не делается (billing не держит проекцию
  entitlements); в «не сделано».

## 5. API (billing, префикс `/api/v1/billing`, путь шлюза уже есть)
`GET seller/payments/account`, `POST seller/payments/account/onboarding|refresh|simulate`; `GET seller/finance` (расширен);
`GET financing/offer?orderId=`, `POST financing/agreements`, `GET financing/agreements?role=buyer|seller`, `POST
financing/agreements/{id}/repay`, `POST financing/jobs/overdue`; `GET subscription/status`, `GET|POST subscription/checkouts/{id}[/simulate]`;
internal `POST /api/v1/internal/billing/subscription-checkouts`. users: `POST companies/me/subscription/checkout`, internal
`POST /api/v1/internal/users/subscriptions/{companyId}/activate`. Метод заказа `deferred` отсутствует: финансирование — отдельная
операция, не Checkout.

## 6. Безопасность
Тенант только из JWT; чужие договоры/аккаунты/переводы — 404. Суммы: `NUMERIC(15,2)`, строки в API (`Amounts.parse`, ≤ 2 знака),
в Stripe — целые гроши. `Idempotency-Key` на создание финансирования; идемпотентные ключи Stripe на каждом create. Секреты только из
env, в логах и ошибках нет ключей (исключения Stripe логируются без заголовков). Вебхук — единственный публичный путь, точный.

## 7. LIVE-тест
`@Tag("live")` `StripeConnectLiveTest` (задача `liveTest`, вне `test/check`): при `STRIPE_SECRET_KEY=sk_test_…` создаёт Express-аккаунт и
Account Link, PaymentIntent PLN с `transfer_group`, подтверждает `pm_card_visa`, пробует перевод на неонбордённый аккаунт (ожидается
чистая ошибка), проверяет подпись вебхука локально вычисленной HMAC, удаляет тестовые аккаунты. Без ключа — Assumptions-skip.

## 8. Тесты
Юнит/IT — Mockito/WireMock-заглушки HTTP Stripe, сеть не используется; Testcontainers-IT для миграции/потока. JaCoCo ≥ 75 % lines+branches
добавлен для `billing.connect*`, `billing.financing*`, `billing.subscription*`.

## 9. Итоговые решения (список)
SDK `stripe-java` (уже в проекте) вместо RestClient; Checkout вместо «голого» PaymentIntent; MOCK/LIVE = существующий `billing.payments.gateway`;
подписка = Checkout subscription mode + активация вебхуком через internal-вызов users; PUT-upgrade остаётся (флаг); финансирование — симуляция,
погашение симулировано; шлюз: точный путь вебхука.

## 10. Итог реализации (уточнения к дизайну)
- Финансирование выключено, пока `billing.financing.enabled=false` (по умолчанию; `true` в `application-local.yaml`): все входы дают 404 `FINANCING_DISABLED`.
- `POST /agreements/{id}/repay` только запускает платёж через провайдера (`createRepaymentCheckout`, metadata `agreementId`), статус остаётся ACTIVE/OVERDUE.
  REPAID ставит только проверенный вебхук провайдера (`FinancingWebhookHandler`, идемпотентно, недоплата игнорируется) либо
  `POST /agreements/{id}/repay/simulate` (404 `BILLING_SIMULATION_DISABLED`, если шлюз не поддерживает симуляцию). Чужой договор — 404 `FINANCING_AGREEMENT_NOT_FOUND`.
- PUT-upgrade остаётся бесплатным, пока `nexlify.subscription-payment.upgrade-requires-payment=false` (иначе 402 `PLAN_PAYMENT_REQUIRED`). План и модули применяются только после подтверждённого платежа (`activatePaid`).
- Вебхуки: точный публичный путь шлюза; секреты (`STRIPE_WEBHOOK_SECRET`, `STRIPE_CONNECT_WEBHOOK_SECRET`) объединяются через запятую.
- Архитектура ограничена замороженным ArchUnit-хранилищем «no package cycles»: новый код лежит в пакетах-потребителях (`connect`, `financing`, `subscription`, `event`),
  связь с `payment` идёт Spring-событиями `billing.event.PaymentSettled` / `RefundCompleted`; `connect.ConnectAwareSellerFinance` (@Primary) подменяет выплаты реальными переводами.
- Возврат: пропорциональный откат перевода (кумулятивно, идемпотентно).
- Сознательно не сделано: гейтинг модуля `DEFERRED_PAYMENT`; зачёт комиссионной фактуры против удержанной комиссии; метка FINANCING в `method` строки фактуры продавца; споры/chargeback, FAILED-переводы, возвраты банковских платежей.
