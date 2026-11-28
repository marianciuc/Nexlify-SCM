# Сценарий демонстрации на защите (15–20 минут)

*Состояние: dev@7b445aa, 28.11.2026. Номера vault NN — заметки Obsidian-хранилища диплома.*

> **Примечание.** Пункт «сценарий защиты» из BL-44 (vault 26 §4). Заменяет набросок ≈ 12 минут из vault 22 §5: тот писался до кода (там Stripe test mode, `make seed`, одобрение Pomorze Bud с письмом — этого на стенде нет или не проверено). Каждый шаг ниже повторяет real-backend spec из `frontend/e2e/`, которые на dev@7b445aa зелёные (11/11, два прогона на хосте сборки), и показывает экраны, снятые этими spec (`docs/superpowers/w2-screens/`, `k3d-screens/`). Источник — заметка vault 77 «Сценарий демонстрации на защите» (Obsidian, `70-Thesis`); этот файл — её копия в репозитории, править обе вместе. Глава защиты — vault 75 §3.

## 1. Что показываем и чем это доказано

| Блок | Тезис записки | Real-backend spec (зелёная на 7b445aa) | Готовые скриншоты |
| :-- | :-- | :-- | :-- |
| Золотой путь (E2E-01) | checkout у двух продавцов, сага, фактуры, оплата, консолидация | `real-backend-e2e01-golden-path.spec.ts`, `real-backend-golden-path.spec.ts` | `e2e01-01-placed.png`, `e2e01-02-partial-paid.png`, `e2e01-03-orders-in-processing.png` |
| Логистика, VRP, EU 561 | jsprit + матрица GraphHopper, экономия против solo, режимы экипажа | `real-backend-e2e05-logistics-savings.spec.ts`, `real-backend-e2e07-pod-photos.spec.ts` | `e2e05-logistics-savings.png`, `e2e07-pod-photos.png` |
| Тендер (E2E-02) | строки каталога и свободного текста, landed cost, award → заказ, раннее закрытие | `real-backend-e2e02-rfq.spec.ts`, `real-backend-e2e04-rfq-early-close.spec.ts` | `e2e02-compare.png`, `e2e02-result.png`, `e2e04-rfq-closed-early.png` |
| Склад и отзыв партии (E2E-05) | PZ с landed cost, FEFO, SSCC, WZ, COGS, trace, отзыв | `real-backend-e2e09-warehouse-cycle.spec.ts` | `e2e09-02-batch-recalled.png` |
| Аналитика | scorecard продавца и прибыль из событий | `real-backend-e2e09-warehouse-cycle.spec.ts` (шаг BL-39) | `e2e09-01-scorecard.png` |
| Мастер-каталог (E2E-04, резерв) | PROVISIONAL → модерация → слияние | `real-backend-e2e08-product-creation.spec.ts` | `e2e08-01-provisional-card.png`, `e2e08-02-merged-redirect.png` |
| KYB и реестры | дело верификации, баллы и тир, реестры MOCK и LIVE | `./gradlew liveTest` в integration (4/4) | — |
| Наблюдаемость | Grafana, алерт → письмо в Mailpit | `k8s/scripts/alerts-synthetic.sh a1 rfq` | — (протокол в vault 20 §7) |

Все демо-пользователи — из сида (`backend/README.md`, «Demo logins»), пароль **`Demo1234!`**.

## 2. Стенд: какой и как поднять

| | Вариант A — k3d (рекомендуется для защиты) | Вариант B — dev-стек на хосте сборки (запасной и для репетиции) |
| :-- | :-- | :-- |
| Почему | канонический демо-стенд (ADR-018): 26 подов, GraphHopper, HPA, Job топиков, Prometheus + Alertmanager + kafka-exporter + Grafana | на нём зелёные все 11 real-backend spec; в DEV-сборке есть панель ролей `DemoRoleBar` — роли переключаются без повторного входа |
| Подъём | `scripts/remote.sh down`, затем `scripts/remote.sh run 'HTTP_PORT=8880 IMAGE_MODE=jar make demo-up'` — финальный замер 436 с (7 мин 16 с), smoke 10/10 | `backend/scripts/dev-down.sh` (освободить порты Mac), `scripts/remote.sh up`, `scripts/remote.sh tunnel` (или постоянный: `scripts/remote.sh tunnel install`) |
| Адреса | `http://app.nexlify.localhost:8880` (портал), `http://grafana.nexlify.localhost:8880`, `http://mail.nexlify.localhost:8880` | `localhost:3000` (Vite), `:8090` (шлюз), `:9090` (Keycloak), `:8025` (Mailpit), `:3001` (Grafana), `:9091` (Prometheus) |
| Вход | только SSO + PKCE через Keycloak (вход по паролю на стенде выключен, ADR-022) | SSO или панель ролей (вход по паролю в профиле `local`, OQ-12) |
| Мониторинг | Grafana: `admin` / ключ `GRAFANA_ADMIN_PASSWORD` из `.env.secrets` (`k8s/scripts/prepare.sh`); алерты A1–A6 с письмами | `scripts/remote.sh run 'docker compose -f Configuration/compose.yml --profile monitoring up -d prometheus grafana'`, Grafana `admin/admin`; **Alertmanager и kafka-exporter нет** — дрилл с письмом невозможен |
| Оплата | FAKE-шлюз со страницей симуляции (Stripe test mode не включён, BL-30) | то же |

**Доступ с Mac к варианту A.** `scripts/remote.sh tunnel` пробрасывает порты dev-стека, но не порт стенда k3d. Нужен отдельный проброс, например `ssh -N -L 8880:127.0.0.1:8880 vm@100.116.3.32`, и браузер, который резолвит `*.localhost` в 127.0.0.1 (Chrome). **Не проверялось:** вход на стенд k3d из браузера Mac через такой проброс (`stand-sso.spec.ts` гонялся на самом хосте сборки). Проверить на репетиции.

## 3. Подготовка

**За день (репетиция, ≈ 1 ч):**
1. Вариант B: `scripts/remote.sh up`, затем `scripts/remote.sh e2e` — ожидается 11/11; screenshots приходят в `docs/superpowers/w2-screens/` (свежий запасной материал).
2. `scripts/remote.sh down`, вариант A: `make demo-up` с `HTTP_PORT=8880`, затем на хосте `cd frontend && STAND_URL=http://app.nexlify.localhost:8880 corepack pnpm exec playwright test -c playwright.stand.config.ts` (1 passed).
3. Пройти разделы 4.1–4.8 руками на варианте A с часами; записать экран (видео — запасной план, vault 75 §4).
4. Проверить на репетиции два места, которые spec проходят через API, а не через UI: виден ли завтрашний рейс в `/driver/today` и какая дата пула у нового заказа (окна доставки — следующий рабочий день, cefbb98; в пятницу это понедельник).

**За 30 минут:**
1. Стенд поднят и прошёл smoke (A: `make demo-up` уже показал 10/10; B: `scripts/remote.sh status`).
2. Окна браузера (в варианте A — отдельные профили Chrome, по одному входу на окно; сессия живёт 30 мин без активности, поэтому вход — не раньше чем за 20 минут):

| Окно | Пользователь | Роль | Для разделов |
| :-- | :-- | :-- | :-- |
| 1 Покупатель | `purchaser@baltyk.pl` (Hurtownia Bałtyk) | PURCHASER | 4.2, 4.4 |
| 2 Продавец 1 | `warehouse@agropol.pl` → `sales@agropol.pl` → `supervisor@agropol.pl` → `admin@agropol.pl` (Agro-Pol) | склад, продажи, начальник склада, владелец | 4.2, 4.4, 4.5, 4.6 |
| 3 Продавец 2 | `warehouse@megatrade.pl` → `sales@megatrade.pl` (Mega-Trade) | склад, продажи | 4.2, 4.4 |
| 4 Платформа | `planner@nexlify.pl` → `verification@nexlify.pl` | LOGISTICS_PLANNER, VERIFICATION_OFFICER | 4.3, 4.7 |
| 5 Водитель (ширина телефона) | `driver@nexlify.pl` (Damian Wilk) | DRIVER | 4.3 |
| 6 Покупатель-владелец (по желанию) | `admin@baltyk.pl` | COMPANY_ADMIN | 4.5 (уведомление об отзыве) |

3. Вкладки: Grafana (дашборд «Саги и Kafka»), Mailpit, терминал с `kubectl -n nexlify get pods` (A).
4. **Не трогать рейс TR-0427** — это припаркованный демо-рейс в IN_PROGRESS.

## 4. Сценарий по минутам

### 4.1 Вступление и стенд — 1 мин (0:00–1:00)
- Терминал (A): `kubectl -n nexlify get pods` — 10 сервисов, шлюз и инфраструктура Running, Job `kafka-topics` и `graphhopper-import` Completed; `kubectl -n nexlify get hpa` — inventory 2–4.
- Сказать: стенд поднимается одной командой за 7 мин 16 с (NFR-005 ≤ 20 мин), топики создаёт Job, авто-создание выключено.

### 4.2 Золотой путь (E2E-01) — 4 мин (1:00–5:00)
1. Окно 1, `/buyer/catalog` → товары двух продавцов (Agro-Pol и Mega-Trade) в корзину → `/buyer/cart` → `/buyer/checkout`: **два заказа**, итоги и цена доставки посчитаны сервером.
2. `/buyer/invoices`: у каждого заказа две фактуры (GOODS и TRANSPORT, номера `FV/YYYY/MM/NNNNN`, PDF) → оплатить один заказ картой на странице симуляции FAKE-шлюза. Сказать: Stripe-интеграция (stripe-java, проверка подписи вебхука) в коде есть, test mode ждёт ключа владельца.
3. Окна 2 и 3 (склад): `/supplier/orders/<заказ>/fulfillment` — отбор (партия по FEFO), упаковка в HU с SSCC, «готово к забору» → отправления READY_FOR_PLANNING.
4. Аргумент: сага `order_saga` с таймаутами и компенсациями, outbox и идемпотентный консьюмер — ни одно событие не теряется при падении пода.

> **Совет.** Второй заказ в E2E-01 оплачен частично картой и переводами, которые регистрирует принимающая сторона (`finance@agropol.pl`, `finance@nexlify.pl`). На защите достаточно одного оплаченного заказа, частичную оплату показать скриншотом `e2e01-02-partial-paid.png`.

### 4.3 Логистика: VRP, экономия, EU 561, водитель — 3,5 мин (5:00–8:30)
1. Окно 4 (`planner@nexlify.pl`), `/logistics/planner` → «Uruchom planowanie» на дату пула заказов → `/logistics/planner/runs/<id>`: оба отправления в **одном рейсе** (консолидация), км и стоимость, **экономия против solo**, источник матрицы (на варианте A — GraphHopper; на `FALLBACK` экономия честно помечается, ADR-013).
2. Открыть рейс (`TripDrawer`): бейдж экипажа «Jeden kierowca / Nocleg w trasie / Podwójna obsada», подсказка по регламенту (WE) 561/2006 (перерыв 45 мин после 4,5 ч, 9 ч в день, отдых 11 ч), доплата за экипаж. `/logistics/settings` — ставки экипажа по перевозчику (SCR-418). Сказать: длинный рейс не отклоняется, планировщик берёт самый дешёвый допустимый режим (solo → ночной отдых → двойной экипаж).
3. «Zatwierdź plan» → рейс утверждён → назначить водителя.
4. Окно 5, `/driver/today` → остановка забора: скан SSCC, пломба → остановка доставки: PoD с подписью и фото (`/driver/stops/<id>/pod`).
5. Окно 1: заказ DELIVERED (живое уведомление по WebSocket) → подтвердить → COMPLETED; на вкладке «Dostawa» — миниатюры фото PoD.
6. Окно 4, `/logistics/reports`: KPI «Oszczędność vs kursy solo» = Σ solo − Σ plan утверждённых прогонов месяца (E2E-05 старой нумерации, `e2e05`).

> **Внимание.** Если завтрашний рейс не виден в `/driver/today`: в ручных прогонах дату рейса сдвигали в SQL (vault 26 §3, «Оговорки»; колонка `trip_date` в таблице `trips` схемы logistic) — только для своего рейса, не для TR-0427. Иначе показать `e2e07-pod-photos.png`.

### 4.4 Тендер → заказ (E2E-02) — 2,5 мин (8:30–11:00)
1. Окно 1, `/buyer/requests/new`: две строки из мастер-каталога (стрейч-плёнка, упаковочная лента) и строка свободного текста (нитриловые перчатки) → опубликовать.
2. Окно 2 (`sales@agropol.pl`), доска тендеров `/supplier/bids/board/<id>` → ставка на все строки (на свободный текст — замена из своего каталога); окно 3 (`sales@megatrade.pl`) — ставка только на L1, дешевле.
3. Окно 1, «Zakończ zbieranie ofert» — тендер закрыт до срока (E2E-04 старой нумерации): новые ставки → 409, продавцы получили уведомление.
4. `/buyer/requests/<id>/compare`: ставки с **landed cost** (цена + доля квоты доставки платформы) → award всего Agro-Pol → `/buyer/requests/<id>/result` → заказ с ценой «przetarg».

### 4.5 Склад: приёмка с landed cost, trace, отзыв партии (E2E-05) — 2,5 мин (11:00–13:30)
1. Окно 2 (`warehouse@agropol.pl`), `/supplier/inventory/documents/new`: PZ на склад POZ1 с доп. затратой TRANSPORT → себестоимость единицы включает распределённую затрату (в spec: 42,00 + 12,00 / 10 = 43,20).
2. `/supplier/inventory/batches/<партия>`: trace FORWARD — заказ, номер WZ, отправление; PDF WZ открывается через шлюз.
3. Переключиться на `supervisor@agropol.pl` → «Wycofaj partię» (DLG-304), причина → «Wycofaj i powiadom»: партия **RECALLED**, затронутые заказы в списке; окно 6 (`admin@baltyk.pl`) — уведомление об отзыве.
4. Сказать: отзыв проходит каскадом по всем партиям, куда товар ушёл перемещениями MM; статус конечный; событие `BatchRecalled` без стоимостных полей.

> **Примечание.** Отзывать лучше партию, принятую в шаге 1 (как делает spec), а не сидовую: RECALLED необратим.

### 4.6 Аналитика — 1,5 мин (13:30–15:00)
- Окно 2 (`admin@agropol.pl`): `/supplier/scorecard` (SCR-227) — показатели продавца из реальных событий (E2E-05 сверяет экран с `GET /analytics/seller/scorecard`); `/supplier/profit` — прибыль и COGS заказа (в spec COGS = 10 × 43,20 = 432,00).
- По желанию `admin@nexlify.pl` → `/admin/analytics` — KPI платформы. Аргумент: хардкода нет, витрины строятся из событий даже не по порядку (`ProfitMartIntegrationTest`).

### 4.7 KYB и реестры — 1,5 мин (15:00–16:30)
- Окно 4 (`verification@nexlify.pl`), `/admin/verification` → дело «Pomorze Bud» (PENDING, MEDIUM, 20 баллов) → секция «Rejestry»: KRS, CEIDG, REGON, Biała lista VAT, VIES, кнопка повторной проверки; дело «Likwidator Trade» (HIGH, ликвидация — одобрение заблокировано).
- Сказать честно: на стенде реестры в режиме MOCK (детерминированно, без интернета); LIVE за флагом `NEXLIFY_REGISTRIES_MODE=LIVE` проверен `./gradlew liveTest` — 4/4 (Biała lista VAT, KRS, VIES, REGON через SOAP-клиент GUS BIR1 на тестовой среде GUS). CEIDG LIVE ждёт токена, боевой REGON — личного ключа GUS. Можно показать вывод `liveTest` заранее записанным.

### 4.8 Наблюдаемость: Grafana и дрилл алерта — 2,5 мин (16:30–19:00)
1. **Запуск дрилла заранее** — в конце раздела 4.4 (≈ 11:00), в отдельном терминале на хосте: `HTTP_PORT=8880 k8s/scripts/alerts-synthetic.sh a1 rfq` (rfq больше не нужен). Ожидание по прогону 28.11: firing через ≈ 183 с, письмо `[FIRING] A1 ServiceDown (1)` ещё через ≈ 31 с (`group_wait`), то есть к ≈ 14:40 письмо уже лежит.
2. Grafana: дашборды «Платформа» (RPS, p95, 5xx, поды), «Саги и Kafka» (outbox pending, lag, DLT = 0, шаги саги), «Логистика».
3. Mailpit (`http://mail.nexlify.localhost:8880`): письмо `[FIRING] A1 ServiceDown (1)` от `alertmanager@nexlify.localhost` для `oncall@nexlify.localhost`, «… app = rfq …»; там же письма портала (например, `[Nexlify] Nowa faktura FV/…` после checkout из 4.2). Скрипт сам вернёт rfq; письмо `[RESOLVED]` придёт ≈ через 4 мин 44 с после возврата (`group_interval` 5 мин) — показать, если успевает.
4. Сказать цифры, которые вживую за 20 минут не показать: A4 (lag со стороны брокера через kafka-exporter) сработал через 630 с; HPA inventory 2 → 4 → 2 под 100 RPS — 0 ошибок из 22 812, p95 131 мс; rolling restart — 0 ошибок из 7 284 (NFR-002); NFR-001 — чтение p95 62 мс, checkout p95 187 мс.

### 4.9 Итог — 1 мин (19:00–20:00)
Таблица «цель → результат → доказательство» из vault 75 §1; честно назвать, что не сделано или ждёт владельца (раздел 6).

**Короткая версия (15 мин):** 4.1, 4.2 (без частичной оплаты), 4.3 (без `/logistics/settings` и отчёта), 4.4 (без раннего закрытия), 4.5 (только отзыв), 4.8 (только письмо); 4.6 и 4.7 — по вопросу комиссии. Резервный блок по запросу: мастер-каталог (E2E-04, `e2e08`) — заявка без совпадения → PROVISIONAL-карточка «Produkt w weryfikacji» → `catalog@nexlify.pl` в `/admin/catalog/moderation` связывает её с эталоном → MERGED; старая ссылка ведёт на эталон (в SPA это MERGED + замена URL роутером, а не HTTP 301).

## 5. Если что-то пошло не так

| Симптом | Что делать |
| :-- | :-- |
| Хост сборки недоступен (Tailscale, сеть аудитории) | запись экрана репетиции; скриншоты `docs/superpowers/w2-screens/` и `k3d-screens/`; протоколы PERF и алертов из `perf/PROTOCOL.md` и `k8s/components/monitoring/README.md` |
| `make demo-up` не поднялся или smoke не 10/10 | переключиться на вариант B (`scripts/remote.sh up` + `tunnel`, затем `status`); дрилл алерта заменить протоколом §7 заметки vault 20 и журналом писем |
| Вход SSO с Mac на стенд k3d не работает | вариант B (там SSO на `localhost:3000` и панель ролей); причина обычно — проброс порта 8880 или резолв `*.localhost` |
| Сессия истекла посреди сценария | войти заново в том же окне (refresh-токен живёт 30 мин без активности) |
| Оплата на странице симуляции не прошла | оплатить переводом: принимающая сторона регистрирует перевод (`finance@agropol.pl` для GOODS, `finance@nexlify.pl` для TRANSPORT), как во втором заказе E2E-01 |
| Прогон планирования пустой или не тот день | запустить прогон на дату пула заказов (следующий рабочий день); если уже есть прогон PROPOSED — сначала утвердить или отклонить его |
| Матрица `FALLBACK` вместо GraphHopper | честно сказать про fallback (haversine × 1,3, флаг `matrixSource`); экономия всё равно считается; GraphHopper — `kubectl -n nexlify logs` пода graphhopper (vault 20 §6.4) |
| Рейс не виден водителю | см. предупреждение в 4.3; запасной экран — `e2e07-pod-photos.png` |
| Алерт не пришёл письмом к нужной минуте | `HTTP_PORT=8880 k8s/scripts/alerts-synthetic.sh alerts` (состояние в Prometheus) и `… mail` (письма); при необходимости показать журнал писем 28.11 из `k8s/components/monitoring/README.md` §3 |
| Что-то сломалось в данных стенда | вариант A пересоздаётся с нуля за ≈ 7 мин (`k3d cluster delete`, `make demo-up`) — в перерыве, не во время показа |

## 6. Что сказать честно (не показывается вживую)

- Stripe test mode не прогонялся: нужен ключ `sk_test` владельца, скрипт `backend/scripts/stripe-test-mode.sh` готов (BL-30).
- CEIDG LIVE (токен) и боевой REGON (ключ GUS) — данные владельца; на стенде реестры MOCK.
- CI на GitHub не запускался: push заблокирован, у токена `gh` нет scope `workflow` (`gh auth refresh -s workflow` — действие владельца); все 6 джобов `ci.yml` зелёные локально на хосте сборки (BL-42).
- Отклонения от спецификации: Alertmanager вместо Grafana Alerting (vault 20 §1); доска док-слотов — только на сегодня; слияние карточки — без HTTP 301; отзыв партии даёт статус RECALLED, а не BLOCKED (vault 34 §15).
- Сид демо-данных — SQL (Flyway `db/seed`, согласовано, F-41), а не через API, как в исходном проекте vault 19 §11.

## 7. Связанные заметки

vault 26 (BL-44) · vault 61 (WP-25) · vault 16 (E2E) · vault 40 · vault 43 · vault 45 · vault 48 · vault 19 · vault 20
