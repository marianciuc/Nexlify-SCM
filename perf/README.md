# Load tests (k6) — PERF-API, PERF-ROLL, PERF-VRP

Scenarios from vault note 16 §6 (NFR-001, NFR-002, NFR-009). Every request goes through the gateway
(`BASE_URL`, default `http://localhost:8090`) with real Keycloak-backed sessions (`POST /api/v1/auth/login`,
password login = profile `local`/`test`, password `Demo1234!`).

> The stand is one laptop (dev-up.sh: 10 JVMs + Postgres, Kafka, Redis, Keycloak, GraphHopper in Docker; or k3d).
> The numbers describe **this stand** and do not transfer to production (note 16 §6, chapter 5).

## k6

Any k6 ≥ 0.50 works. Without a system install:

```bash
# release binary next to the scripts (ignored by git); use macos-arm64 / linux-amd64 as appropriate
mkdir -p perf/.bin && curl -sSL -o /tmp/k6.zip https://github.com/grafana/k6/releases/download/v1.4.2/k6-v1.4.2-macos-amd64.zip \
  && unzip -j -o /tmp/k6.zip '*/k6' -d perf/.bin
# or Docker (the gateway on the host):
docker run --rm -i -v "$PWD/perf:/perf" -w / -e BASE_URL=http://host.docker.internal:8090 grafana/k6 run /perf/api.js
```

Run from the repository root (the VRP CSV is written to `perf/results/`).

## Scenarios

| Script | Load | Thresholds (k6 fails on breach) |
| :-- | :-- | :-- |
| `api.js` — PERF-API | `constant-arrival-rate` 50 RPS × 5 min: 70 % catalog reads (`GET /catalog/master-products` with search/sort, `…/{id}`), 20 % order reads (`GET /orders?role=buyer`, `/orders/{id}`), 10 % checkout (`POST /checkout/quote` → `POST /checkout` → `POST /orders/{id}/cancel`) | `http_req_duration{type:read} p(95)<300`, `{type:checkout} p(95)<800`, `http_req_failed<0.01` |
| `roll.js` — PERF-ROLL | 20 RPS reads (catalog/inventory + orders) × 3 min while `orders` and `inventory` restart | `http_req_failed == 0` |
| `hpa.js` — PERF-HPA | catalog reads only (inventory), `ramping-arrival-rate` 20 → `RATE` (100) RPS in 30 s, 3.5 min at `RATE`, spread over 12 seed accounts (gateway limit 20 req/s per user on the stand); run on k3d with `kubectl get hpa inventory -w` | `http_req_failed<0.01` (the run is judged by the HPA going 2 → 4 → 2 with 0 failures, `PROTOCOL.md`) |
| `vrp.js` — PERF-VRP | planner runs (`POST /logistics/planning/runs` → poll → reject), `RUNS` (10) per date | none; one CSV row per run: `solveMillis` (server `computedAt − createdAt`), `wallMillis`, `savingsPct` = (soloCost − Σ trip cost) / soloCost, `avgFill` = mean over trips of max(weight, LDM fill), `matrixSource` |

`type:checkout` is the `POST /checkout` call only; the quote (`type:quote`) and the cancel (`type:cancel`) are
reported separately, together with per-endpoint sub-metrics (`name:` tags), so the summary shows where time goes.

```bash
perf/.bin/k6 run perf/api.js                                   # full PERF-API (5 min, 50 RPS)
RATE=10 DURATION=30s perf/.bin/k6 run perf/api.js             # smoke
perf/.bin/k6 run perf/roll.js & sleep 20 && kubectl -n nexlify rollout restart deploy/orders deploy/inventory; wait   # k3d
DURATION=30s perf/.bin/k6 run perf/roll.js                    # local smoke (no rolling restart with dev-up.sh)
BASE_URL=http://api.nexlify.localhost:8880 perf/.bin/k6 run perf/hpa.js   # k3d: HPA inventory 2 → 4 → 2 (password login on)
DATES=2026-12-01,2026-12-02,2026-12-03 RUNS=10 perf/.bin/k6 run perf/vrp.js   # one date per pool size (25/50/100)
RUN_IDS=1187,1188 perf/.bin/k6 run perf/vrp.js                # read-only metrics of finished runs
```

| Env | Default | Used by |
| :-- | :-- | :-- |
| `BASE_URL` | `http://localhost:8090` | all |
| `PASSWORD` | `Demo1234!` | all |
| `BUYERS` | `admin@baltyk.pl,purchaser@megatrade.pl,admin@megatrade.pl` | api, roll |
| `READERS`, `RAMP`, `HOLD` | 12 seed accounts / `30s` / `3m30s` (`RATE` 100, `VUS`/`MAX_VUS` 80/200) | hpa |
| `RATE`, `DURATION`, `VUS`, `MAX_VUS` | 50 / `5m` / 60 / 120 (roll: 20 / `3m` / 30 / 60) | api, roll |
| `CHECKOUT_SHARE`, `ORDERS_SHARE` | 0.10 / 0.20 | api |
| `DEBUG=1` | off | api: logs failing quote responses |
| `PLANNER`, `DATES`, `RUNS`, `RUN_IDS`, `KEEP=1`, `CSV`, `POLL_TIMEOUT_S` | `planner@nexlify.pl`, –, 10, –, reject runs, `perf/results/vrp-<ts>.csv`, 600 | vrp |

## Side effects and clean-up

- **Checkout creates real orders.** Each one is cancelled in the same iteration while still `SUBMITTED`
  (`POST /orders/{id}/cancel {reason: other}`, retried on 409), so a buyer never collects unpaid orders and the
  checkout risk rule R4 (≥ 3 `AWAITING_PAYMENT`/`PAYMENT_FAILED` → 422 `ORDER_RISK_TOO_MANY_UNPAID`) is not
  triggered. `teardown()` cancels every order of the load buyers placed after `setup()` that is still open.
  Because of that teardown, `purchaser@baltyk.pl` (used by the Playwright E2E specs) is not a default load buyer.
- Cancelled orders stay in the buyers' history; `GET /orders?role=buyer` is unpaged, so its latency grows with every
  run (see the smoke results). Reset the orders schema (backend/README.md, "pristine demo dataset") before a
  measured run.
- **E-mail backlog.** Every checkout notifies ≈ 5 people; a 5-minute PERF-API run queues ≈ 7 000 mails in
  `notification.email_outbox` (sent at ≈ 150/min to Mailpit), which delays the Mailpit checks of the E2E specs for
  hours. After a run, park them (see PROTOCOL.md, "Побочные эффекты"): status `FAILED` for the pending mails of the
  cancelled orders the load buyers placed in the run window.
- PERF-VRP rejects every run it starts (`KEEP=1` keeps them `PROPOSED`). A date that already has an open run
  answers 409 `PLANNING_RUN_EXISTS`, an empty pool 422 `POOL_EMPTY`; the script records the row and moves on.

## Data and deviations from note 16

- **Buyers.** Note 16 asks for 20 seeded buyers. The `local` seed has two BUY companies with two buyer accounts each
  (backend/README.md, demo logins); PERF-API spreads the load over those (3 by default, see above). More buyers need
  new companies through KYB (`POST /companies/register` → verification → invitation e-mail): not done, the seed is
  the data source as note 16 says. Tokens are taken in `setup()`; opaque access tokens live ≤ 300 s, so a VU logs
  in again after a random 120–270 s per account (`type:auth`, outside the thresholds). A fixed age made every VU
  log in within the same second, a burst of Keycloak password grants no real client population produces.
- **VRP pools of 25/50/100 shipments.** The public API cannot create shipments: they enter the planning pool from
  `ShipmentReady` (order paid → picked → handling units → ready). `perf/seed/vrp_pool.py` (the generator note 16
  calls `seed/shipments.py`) prints SQL for three far-future dates (2027-03-01/02/03 → 25/50/100 shipments, fixed
  seed, ids `ee0000…`); `--snap http://localhost:8989` moves every point onto the GraphHopper graph so the matrix is
  not a haversine fallback, `--clean` removes the rows:
  `python3 perf/seed/vrp_pool.py --snap http://localhost:8989 | docker exec -i nexlify-postgres psql -U postgres -d nexlify_logistic`,
  then `DATES=2027-03-01,2027-03-02,2027-03-03 RUNS=3 perf/.bin/k6 run perf/vrp.js`. The first run of a date
  builds the matrix cold (PERF-VRP-1), the next ones run on the warm cache (PERF-VRP-2).
- **VRP demonstration pool of 60 shipments.** `perf/seed/vrp_demo60_source.sql` holds the source rows
  (`DST/2026/12/9600`–`9659`); load it only if they are missing from `nexlify_logistic`. `perf/seed/vrp_demo60.sql`
  clones them to the free date 2027-03-04 (`DATES=2027-03-04`); `vrp_pool.py --clean` removes the clone.
- **Checkout latency** in the note is the checkout call; the quote that precedes it is measured separately.

## Protocol

Measured runs, bottlenecks found and fixed, before/after tables and the environment: [PROTOCOL.md](PROTOCOL.md)
(27.11.2026). The table below is the earlier smoke run, kept for history.

## Smoke results (26.11.2026, dev laptop, dev-up.sh, other agents active on the same stack)

| Run | Requests | p95 read | p95 checkout | p95 quote | http_req_failed |
| :-- | --: | --: | --: | --: | --: |
| PERF-API 5 RPS × 20 s | 144 | 1.48 s | 2.33 s | 5.75 s | 0.00 % |
| PERF-API 10 RPS × 30 s | 364 | 3.77 s | 2.89 s | 7.33 s | 0.54 % (2 quotes) |
| PERF-API 50 RPS × 20 s | 715 (404 iterations dropped, VU cap 100) | 13.3 s | 29.4 s | 30.8 s | 0.69 % (quotes) |
| PERF-ROLL 20 RPS × 30 s, no restart | 576 (31 dropped) | 6.29 s | – | – | 0.00 % |

Bottlenecks visible in the per-endpoint breakdown: `GET /orders?role=buyer` (unpaged buyer projection, p95 2.1 s at
5 RPS, 13–21 s under load) and `POST /checkout/quote` (sourcing + delivery quote). Catalog reads are 150–200 ms
median at low load. NFR-001 (p95 read ≤ 300 ms at 50 RPS) is **not met on this stand**.

PERF-VRP (read-only over existing runs; `DATES=2026-11-27` was blocked by an open run → 409 `PLANNING_RUN_EXISTS`):

| run | shipments | trips | unassigned | solveMillis | savingsPct | avgFill | matrix |
| --: | --: | --: | --: | --: | --: | --: | :-- |
| 1187 | 3 | 1 | 0 | 60000 (seed timestamps) | 32.10 | 0.592 | FALLBACK |
| 1188 | 8 | 3 | 3 | 283 | −12.54 | 0.326 | FALLBACK |
| 1190 | 5 | 1 | 4 | 105 | −91.53 | 0.164 | FALLBACK |
| 1192 | 2 | 1 | 0 | 207 | 16.13 | 0.500 | FALLBACK |
