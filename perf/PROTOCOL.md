# Протокол нагрузочных испытаний PERF-API / PERF-VRP — 27.11.2026

Цели из vault: SRS (note 04) NFR-001, NFR-002, NFR-009; стратегия тестирования (note 16 §6); логистика (note 21 §11).

| Требование | Цель | Сценарий |
| :-- | :-- | :-- |
| NFR-001 | чтение p95 ≤ 300 мс при 50 RPS; checkout p95 ≤ 800 мс; `http_req_failed` < 1 % | `perf/api.js` (PERF-API): 50 RPS × 5 мин, 70 % каталог / 20 % заказы / 10 % checkout |
| NFR-002 | 0 неуспешных запросов при `kubectl rollout restart deploy/orders deploy/inventory`; HPA inventory 2→4 под нагрузкой | `perf/roll.js` (PERF-ROLL) и `perf/hpa.js` (PERF-HPA), нужен k3d с ≥ 2 репликами |
| NFR-009 / PERF-VRP-2 | прогон 100 отправлений / 10 ТС ≤ 30 с при прогретом кеше матрицы, решатель ≤ 20 с | `perf/vrp.js` + `perf/seed/vrp_pool.py` |
| PERF-VRP-1 | холодная матрица 100 отправлений: измеряется, ориентир ≤ 120 с | то же, первый прогон даты |
| PERF-VRP-3 | экономия к соло ≥ 15 % (демо-набор 60 отправлений) | `savingsPct` в CSV |

## Стенд

- MacBook Pro, Intel i9-9880H (8 ядер / 16 потоков), 16 ГБ RAM; во время прогонов занято 5–11 ГБ swap.
- `backend/scripts/dev-up.sh`: 10 JVM (`-Xms128m -Xmx512m -XX:TieredStopAtLevel=1`), Docker Desktop VM 7.6 ГБ
  (Postgres 16, `max_connections` 300; Kafka, Redis, Keycloak 26, Mailpit, GraphHopper).
- Gateway rate limit: dev-умолчания 500 rps / burst 1000. За все прогоны ни одного 429 (`http_req_failed` ≤ 0.09 %,
  все неуспешные запросы — 5xx quote/login).
- **Стенд общий.** Параллельно работали другие агенты: `./gradlew check/test` для users, inventory, orders,
  integration (Testcontainers), `eslint`, `tsc`. Load average хоста во время прогонов 18–176 (у `run.sh`
  записывается каждые 5 с). Это главный источник разброса, см. «Почему цели не достигнуты».
- k6 v1.4.2 (`perf/.bin/k6`), из корня репозитория.

## Найденные узкие места и исправления

| # | Причина (доказательство) | Исправление |
| :-- | :-- | :-- |
| 1 | **users: логин держал соединение пула всё время запроса к Keycloak.** `AuthService.login/exchangeCode/refresh` были `@Transactional` и внутри ждали Keycloak (password grant = PBKDF2, под нагрузкой секунды). Пул 10 соединений заканчивался, `GET /companies/{id}/locations` (каждый quote/checkout) ждал до таймаута пула 30 с: `hikaricp_connections_acquire_seconds_max{service="users"}` = 31.2 с, `hikaricp_connections_timeout_total` = 1, этот эндпоинт max 32 с, статус 500. | Транзакции с этих методов сняты (чтения через репозитории, `LoginStamps.touch` в своей транзакции, ленивых полей нет). После: acquire max 1.3 с, 0 таймаутов. |
| 2 | **orders: quote держал транзакцию на время всех удалённых вызовов** (inventory pricing и sourcing, users location, logistic quote по каждому продавцу). Чтения заказов стояли в очереди за quote: `hikaricp_connections_acquire_seconds_max{service="orders"}` = 7.3 с. | `CheckoutService.quote` без транзакции. Строки quote самодостаточны и истекают сами. |
| 3 | **orders: checkout (`place`) так же держал соединение на удалённых вызовах.** | `place` в две фазы: удалённая часть вне транзакции, запись (группа, заказы, сага, outbox) в одной короткой `TransactionTemplate`. Повтор по Idempotency-Key проверяется до и внутри транзакции; уникальный индекс `ux_checkout_groups_key` остаётся. |
| 4 | **Сам нагрузочный сценарий создавал «лавину» логинов.** Каждый VU перелогинивался ровно через 240 с: ≈ VUs × покупатели password grant за одну секунду. Окно 240–270 с: p95 10.9 с, load 176. | Возраст токена в `perf/lib/common.js` теперь случайный на VU и аккаунт (120–270 с). Реальные клиенты так одновременно не логинятся. |
| 5 | Gateway: `AsyncAppender includeCallerData=true` при паттернах без `%C/%M/%L` (по обходу стека на каждое событие, 2 события на запрос). | `includeCallerData=false`. |
| 6 | PERF-VRP: пулов на 25/50/100 отправлений нет, публичный API отправления не создаёт. | `perf/seed/vrp_pool.py`: детерминированные пулы 2027-03-01/02/03, точки привязаны к дорожному графу (`--snap`, GraphHopper `/nearest` и `/route` для car и truck), `--clean` для очистки. `vrp.js` логинится на каждый прогон: раньше токен истекал после ~5 мин и последние прогоны получали 401. |
| 7 | Решатель jsprit останавливался после 1-й итерации (часть A), а `max-time-limit-s` = 30 больше бюджета решателя NFR-009 (20 с). | `TimeTermination` зарегистрирован как listener (HIGH), `max-time-limit-s: 20`, повторные решения FloorPackingCheck берут остаток того же бюджета. |

Проверено и в порядке: N+1 в `GET /orders` нет (`default_batch_fetch_size: 100`, bulk-загрузка в `OrderViewMapper`).
Индексы для горячих запросов есть (`seq_scan` только на маленьких таблицах: shedlock, recipients, справочники).
Gateway проверяет opaque-токен одним GET в Redis на запрос, без синхронного вызова сервисов.

## PERF-API: результаты (50 RPS, мс)

| Прогон | Load хоста (начало → конец) | read p95 / p99 / max | checkout p95 / p99 / max | quote p95 | `GET /orders` p95 | failed | RPS | dropped |
| :-- | :-- | :-- | :-- | --: | --: | --: | --: | --: |
| до, 60 с (`api-50rps-60s-before.json`) | ~10 | **221** / 791 / 1134 | **672** / 902 / 1218 | 769 | 320 | 0 % | 60.2 | 0 |
| до, 5 мин (`api-50rps-5m-before.json`) | 11 → 61 | 316 / 1219 / 7037 | 1531 / 7736 / 11416 | 3731 | 1120 | 0 % | 54.6 | 1704 |
| до, 5 мин + профилирование (`…-before-profiled.json`) | 20 → 176 (gradle) | 709 / 1954 / 5682 | 3239 / 4708 / 7743 | 4500 | 1751 | 0 % | 57.0 | 782 |
| после 1, 2, 4 (`…-after-auth-quote.json`) | 20 → 121 (gradle в 39 из 64 замеров) | 510 / **875** / **1751** | 869 / **1624** / **2556** | 1246 | 599 | 0 % | 57.9 | **13** |
| после + JIT C2 (`…-after-c2-jit.json`) | 61 → 60 | 954 / 2435 / 8066 | 5124 / 10463 / 13995 | 6137 | 1985 | 0.09 % | 49.2 | 1697 |
| после 1–5 (`…-after-all.json`) | 33 → 156 | 1437 / 4412 / 5966 | 5821 / 9044 / 10598 | 5950 | 1841 | 0.07 % | 55.4 | 571 |
| после 1–5, повтор (`…-after-all-rerun.json`) | 18 → 143 | 2693 / 5160 / 8400 | 5427 / 9667 / 11705 | 6425 | 2869 | 0.08 % | 54.0 | 1332 |

Неуспешные запросы после исправлений (0.07–0.09 %) — это `DEPENDENCY_UNAVAILABLE` в quote (2 с таймаут к
inventory/logistic) и 500 от Keycloak на логине при load > 100, всё в пределах порога 1 %.

### Почему цели не достигнуты

Измеренные p95 по-прежнему выше целей: чтение 510–2693 мс против 300, checkout 869–5821 мс против 800.

1. **Те же сценарий и код на свободном хосте цели выполняют.** 60-секундный прогон при load ≈ 10: read p95 221 мс,
   checkout p95 672 мс.
2. **Задержка растёт вместе с нагрузкой хоста, которую создаёт не этот сценарий.** Медиана простого индексного
   чтения `GET /catalog/master-products/{id}` выросла с 18–25 мс (свободный хост) до 290–850 мс в минуты, когда
   параллельно шли сборки и тесты других агентов. Docker VM брала до 425 % CPU (Testcontainers), gradle-воркеры
   по 300–430 %. Заметный вклад даёт и асинхронная часть самого стенда: каждый checkout и cancel рассылает
   уведомления ≈ 5 получателям. notification обрабатывал около 4 событий/с при входящих ≈ 10/с и нагружал CPU
   ещё минуты после прогона (120 %). За прогоны накопилось 56 тыс. писем в `email_outbox`.
3. **Пулы соединений больше не исчерпываются.** Это показывают метрики Hikari выше: у users 31 с → 1.3 с,
   0 таймаутов. Остаток очереди в orders (acquire max 5 с) появляется только при load > 100.
4. **JIT C2 (как в production-образе) на перегруженном 16-поточном хосте не помог.** Дополнительная компиляция и
   память при уже занятом swap. Стенд возвращён к dev-умолчанию (C1).

Вывод: на этом ноутбуке, когда на нём параллельно идут сборки и тесты, NFR-001 не выполняется. Подтверждённые
причины на стороне кода (пулы, держащие соединение во время удалённых вызовов, и «лавина» логинов в сценарии)
устранены. Лучший 5-минутный прогон после исправлений: p99 чтения 875 мс (было 1219–1954), max 1.75 с (было 5.7–7 с),
dropped 13 (было 782–1704). Чтобы закрыть NFR-001 формально, нужен прогон на выделенной машине или k3d без
параллельных сборок, с теми же скриптами и командой `RATE=50 DURATION=5m perf/.bin/k6 run perf/api.js`.

## PERF-VRP (NFR-009): `perf/results/vrp-2026-11-27-nfr009.csv`

Парк перевозчика демо — 11 ТС (3 типа, 4 базы); матрица GraphHopper (car + truck), бюджет решателя 20 с.

| Пул | Прогон | solveMillis (весь прогон) | Решатель | Рейсы | Без назначения | Экономия к соло | avgFill |
| :-- | :-- | --: | :-- | --: | --: | --: | --: |
| 25 | 1 (холодная матрица) | 50 492 | 20.0 с, 807 итераций | 5 | 0 | 57.5 % | 0.73 |
| 25 | 2 / 3 (прогретый кеш) | 21 623 / 22 226 | 20.0 с | 5 | 0 | 57.5 % | 0.73 |
| 50 | 1 (холодная) | 73 637 | 20.1 с, 379 итераций | 9 | 0 | 52.9 % | 0.74 |
| 50 | 2 / 3 | 22 120 / 21 235 | 20.0 с | 9 | 0 | 52.9 % | 0.74 |
| 100 | 1 (холодная) | 198 919 | 20 с | 11 | 22 | 34.7 % | 0.72 |
| **100** | **2 / 3 (PERF-VRP-2)** | **25 494 / 23 760** | **≤ 20.1 с** | 11 | 16 | 39.7 % | 0.74 |

- PERF-VRP-2 **выполнен**: 100 отправлений, прогретый кеш, 23.8–25.5 с ≤ 30 с; решатель ≤ 20 с (по логам jsprit
  «took 20.0x seconds», остановка по времени после сотен итераций, а не после 1-й).
- PERF-VRP-1: холодная матрица на 100 отправлений заняла 199 с при ориентире ≤ 120 с. Цель — «измеряется»,
  ориентир превышен на этом перегруженном хосте.
- PERF-VRP-3: экономия 35–58 % на синтетических пулах (не демо-набор из 60 отправлений главы 5) — ≥ 15 %.
- 16–22 отправления из 100 остаются без назначения: 11 машин на один день не хватает (вместимость и смена 13 ч).

## PERF-ROLL (NFR-002)

На ноутбуке не измерялся (у `dev-up.sh` один процесс на сервис, k3d в 16 ГБ не помещается). Измерен 28.11.2026 на
стенде k3d (overlay `local`, хост vm-1: 20 ядер / 31 ГБ, k6 v1.4.2 на том же хосте), `k8s/README.md`:
orders ×2 и inventory ×2 (HPA 2–4), PDB `minAvailable: 1`, `maxSurge 1 / maxUnavailable 0`, preStop `sleep 10`,
`server.shutdown=graceful` (25 с), readiness `/actuator/health/readiness`. Запросы идут через Traefik и gateway ×2.

```bash
k8s/scripts/alerts-synthetic.sh login on        # вход по паролю для k6 (ADR-022: на стенде выключен), потом `login off`
BASE_URL=http://api.nexlify.localhost:8880 k6 run --summary-export perf/results/roll-k3d-<ts>.json perf/roll.js &
sleep 25; kubectl -n nexlify rollout restart deploy/orders deploy/inventory; wait
```

| Прогон | Rolling restart orders + inventory | Запросов | Неуспешных | read p95 / p99 / max | Итераций (из 3600) | Файл |
| :-- | :-- | --: | --: | :-- | --: | :-- |
| 1 (06:13) | 06:14:08 → 06:15:32 (84 с, оба Deployment) | 3 646 | **0 (0.00 %)** | 48 / 113 / 1 290 мс | 3 601, 0 dropped | `roll-k3d-2026-11-28T06-13.txt` |
| 2 (06:16) | 72 с | 3 638 | **0 (0.00 %)** | 25 / 48 / 691 мс | 3 601, 0 dropped | `roll-k3d-2026-11-28T06-16.txt` |

**NFR-002 (rolling restart без неуспешных запросов) выполнен**: 0 из 7 284 запросов за два прогона; порог
`http_req_failed rate==0` зелёный. Максимумы 0.7–1.3 с — запросы на прогревающийся JIT нового пода сразу после
readiness. Правки readiness/preStop/graceful shutdown не понадобились. Вторая часть NFR-002 (HPA inventory 2→4
под нагрузкой) этим сценарием не проверяется: 20 RPS смешанного чтения дают inventory ≈ 63 % от request, ниже
цели 70 % — для неё отдельный сценарий PERF-HPA ниже.

## PERF-HPA (NFR-002, часть 2: HPA inventory 2 → 4 и обратно)

Цель note 19 §9 без изменений: HPA inventory `minReplicas 2`, `maxReplicas 4`, CPU 70 % от request 150m
(`k8s/components/ha-demo/hpa.yaml`); metrics-server входит в k3s (`kube-system/metrics-server` 1/1). Сценарий
`perf/hpa.js`: только чтение каталога (inventory) через Traefik → gateway ×2, `ramping-arrival-rate` 20 → 100 RPS
за 30 с, затем 3,5 мин на 100 RPS. Лимит шлюза на стенде — спецификационный (20 req/s, burst 40 на пользователя),
поэтому нагрузка распределена по 12 демо-аккаунтам (≤ 8,5 req/s на аккаунт, 0 ответов 429). Прогон короче 300 с —
срока жизни токенов из `setup()`, без повторных логинов. Зонд перед прогоном: 100 RPS ≈ 1,3 CPU на inventory
(4 пода: 210 % от request), т. е. на 2 подах ≈ 420 %.

```bash
HTTP_PORT=8880 k8s/scripts/alerts-synthetic.sh login on
BASE_URL=http://api.nexlify.localhost:8880 k6 run --summary-export perf/results/hpa-k3d-<ts>.json perf/hpa.js &
while true; do kubectl -n nexlify get hpa inventory --no-headers; kubectl top pods -n nexlify -l app.kubernetes.io/name=inventory; sleep 10; done
HTTP_PORT=8880 k8s/scripts/alerts-synthetic.sh login off
```

Прогон 28.11.2026, стенд k3d overlay `local` (хост vm-1, k6 v1.4.2 на том же хосте), лог опроса раз в 10 с —
`perf/results/hpa-k3d-2026-11-28T18-02-watch.log`, итог k6 — `hpa-k3d-2026-11-28T18-02.{txt,json}`:

| Время | HPA (CPU от request) | Реплики (ready) | Что произошло |
| :-- | :-- | :-- | :-- |
| 18:02:59 | 5 % | 2 (2/2) | старт k6 |
| 18:03:50 | 68 % | 2 (2/2) | 100 RPS достигнуто |
| 18:04:01 | 110 % | желаемо 4 (2/4) | HPA: `New size: 4; reason: cpu resource utilization above target` (≈ 60 с от старта) |
| 18:05:15 | 308 % | 4 (4/4) | новые поды Ready (старт JVM ≈ 70 с, ~1,4 CPU каждый во время старта) |
| 18:07:02 | — | 4 | конец k6 |
| 18:07:38 | 24 % → 6–12 % | 4 | нагрузки нет, окно стабилизации scale-down 300 с |
| 18:12:34 | 10 % | 2 (2/2) | HPA: `New size: 2; reason: All metrics below target` (5 мин 32 с после конца нагрузки) |

| Метрика | Значение |
| :-- | :-- |
| Запросов | 22 812 (94 RPS в среднем с учётом разгона) |
| **Неуспешных** | **0 (0,00 %)**, 429 — 0, проверка `catalog 200` 100 % |
| read p50 / p95 / p99 / max | 12 / 131 / 279 мс / 1,4 с (хвост — запросы на прогревающиеся новые поды и CPU стартующих JVM) |

**NFR-002, часть HPA: выполнено** — inventory масштабировался 2 → 4 под нагрузкой и вернулся к 2 после неё, без
неуспешных запросов; цель HPA (70 %) не снижалась.

Первый прогон (17:38, `hpa-k3d-2026-11-28T17-38-relogin-storm.txt`) тоже показал 2 → 4 (17:38:55, 35 с от старта) и
обратно 4 → 2 (17:51), но 4,70 % неуспешных: 1 714 из 1 732 — `POST /auth/login`, сценарий тогда перелогинивал
каждый VU по каждому аккаунту через 4 мин (до 200 VU × 12 аккаунтов password grant в Keycloak за секунды, 429 и
5xx users → письмо A2 HighErrorRate в Mailpit); чтений каталога упало 18 из 33 944. Сценарий исправлен (без
перелогина, прогон в пределах жизни токена), это нагрузка на users/Keycloak, а не на inventory.

## Побочные эффекты прогонов (сделано)

- Каждый checkout сценария создаёт настоящий заказ (сразу отменяется) и ≈ 5 писем. 55 566 писем этих заказов в
  `notification.email_outbox` переведены в `FAILED` с пометкой
  `PERF-API 27.11 load-test mail (cancelled perf order), parked; revert: status=PENDING`. Иначе Mailpit-проверка
  E2E-01 ждала бы очередь около 6 ч (≈ 155 писем/мин).
- Синтетические отправления PERF-VRP удалены (`vrp_pool.py --clean`), все 15 прогонов на 2027-03-0x — `REJECTED`.

## Final control run (27.11.2026 20:43, after all fixes, no parallel builds)

`RATE=50 DURATION=5m perf/.bin/k6 run perf/api.js` → `perf/results/api-2026-11-27-quiet-final.json`.
Host load average 14 at start, 39 at the end (k6 + 10 JVMs + Kafka/Postgres/Keycloak/GraphHopper on one 8C/16 GB machine).

| Metric | Target | Result |
| :-- | :-- | :-- |
| read p95 | ≤ 300 ms | 1.06 s ✗ |
| checkout p95 | ≤ 800 ms | 1.97 s ✗ |
| http_req_failed | < 1 % | 0.14 % ✓ |
| quote / checkout success | — | 99 % / 98 % (3 and 21 failures, 503 DEPENDENCY_UNAVAILABLE on 2 s read timeouts) |

NFR-001 remains **not met on this stand**; tail latencies (max 12–18 s) coincide with host saturation. A formal
measurement needs a dedicated environment (k3d with resources per note 19, or separate load-generator host).

## Run on the build host (28.11.2026) — NFR-001 met

Host `vm-1` (Ubuntu in WSL2, 20 logical cores, 31 GB; whole stack + k6 on it, `scripts/remote.sh perf -e RATE=50 -e DURATION=5m perf/api.js`),
same scripts and code as the laptop runs → `perf/results/api-2026-11-28-vm1.json`.

| Metric | Target | Result |
| :-- | :-- | :-- |
| read p95 | ≤ 300 ms | **62 ms** ✓ |
| checkout p95 | ≤ 800 ms | **187 ms** ✓ |
| http_req_failed | < 1 % | **0.00 %** ✓ |

This confirms the laptop results above were bound by host saturation (16 GB, swap), not by the code.

## Database-per-service series (15.12.2026)

Same build host and scenarios, after the split into one database per service. Raw data:
`perf/results/dbps-2026-12-15/` (git-ignored). No HTTP errors in any k3d run.

| Run | Stand | Result |
| :-- | :-- | :-- |
| PERF-API, 50 iter/s, 5 min | JVM processes | read p95 26.7 ms, checkout 76.3 ms, quote 106.1 ms ✓ |
| PERF-VRP, 100 shipments | JVM processes | warm cache 21.1 s ✓ (≤ 30 s), cold 56.8 s |
| PERF-ROLL ×2 | k3d | 0 failed of 7 282, read p95 48 / 31 ms ✓ |
| PERF-HPA | k3d | 0 failed of 22 812, read p95 16 ms, 4 replicas wanted after 51 s, ready after 71 s ✓ |
| PERF-SPIKE 50 → 150 → 50 | k3d | 63 369 requests, p95 53 → 78 → 40 ms, orders outbox ≤ 88 |
| PERF-SOAK, 50 iter/s, 40 min | k3d | 143 856 requests, p95 40.4 ms, no upward trend, outbox ≤ 48 |

PERF-STRESS, three runs on k3d (p95 in ms, runs 1 / 2 / 3):

| Rate | All p95 | Read p95 (≤ 300) | Checkout p95 (≤ 800) | Outcome |
| :-- | :-- | :-- | :-- | :-- |
| 200 iter/s | 89–95 | 46–52 | within the limit | ✓ |
| 300 iter/s | 487 / 612 / 503 | 421 / 539 / 413 | 619 / 762 / 648 | ✗ read threshold |
| 400 iter/s | up to 9–11 s | – | – | stopped by the watchdog; 2 701 / 4 877 / 3 219 iterations dropped |

**Compared with the shared-database run of 09.12** (one run): at 300 iter/s p95 was 121.7 ms, reads 83.7 ms, CPU 9.9
cores against 11.3–11.5 now. The cause is **not established**. Windows programs were using the host during runs 2 and 3
(a game about 1 core, `logioptionsplus_agent` about 0.9, `WinStore.App` about 0.3; not measured in run 1), and the
gateway, which has no database, also used more CPU. Do not read the difference as the cost of the split until STRESS
is repeated on a quiet host.

Side effects: the e-mails the runs queued were marked `FAILED`; 40 test buyers and their orders remain on the k3d stand.
