# Monitoring: the six NFR-008 alerts (BL-43)

Prometheus v2.55.1 (kubernetes_sd over the pods of `nexlify`, job `nexlify-pods`) evaluates
[`files/alert-rules.yml`](files/alert-rules.yml) — A1–A6 of vault note 20 §5 — and sends firing/resolved alerts to
Alertmanager v0.27.0 ([`alertmanager.yaml`](alertmanager.yaml), [`files/alertmanager.yml`](files/alertmanager.yml)),
which mails them through the in-cluster Mailpit (SMTP `mailpit:1025`, one mail per alert id, subject
`[FIRING|RESOLVED] <id> <alertname> (<n>)`, to `oncall@nexlify.localhost`). Note 20 §1 planned Grafana Alerting →
Mailpit instead; Alertmanager was chosen because the rules already live in Prometheus (one place for rules and
routing, `amtool check-config` / promtool testable). Broker-side consumer lag for A4 comes from kafka-exporter v1.9.0
([`kafka-exporter.yaml`](kafka-exporter.yaml), scraped by job `nexlify-pods` through its pod annotations).
NetworkPolicies of these pods: [`networkpolicies.yaml`](networkpolicies.yaml) (prometheus → alertmanager :9093 and
→ kafka-exporter :9308, alertmanager → mailpit :1025, kafka-exporter → kafka :9092).

Mails: `http://mail.nexlify.localhost[:HTTP_PORT]` (UI), `…/api/v1/messages` (API),
`k8s/scripts/alerts-synthetic.sh mail` (list).

## 1. Unit tests (promtool)

[`files/alert-rules.test.yml`](files/alert-rules.test.yml): for every rule a series that breaks the threshold
longer than `for` (expects the alert with its labels and rendered annotations) and a near miss (below the threshold,
or still pending, or a different job) that must stay silent.

```bash
promtool check rules k8s/components/monitoring/files/alert-rules.yml   # SUCCESS: 8 rules found
promtool test rules  k8s/components/monitoring/files/alert-rules.test.yml   # SUCCESS
```

| Rule | Fires on | Stays silent on |
| :-- | :-- | :-- |
| A1 ServiceDown | `up == 0` for 2.5 min (rfq); app with no target left after scale-to-0 (rfq) | pending at 1 min; a pod replaced by a rolling restart; job `prometheus` |
| A2 HighErrorRate | orders 9.1 % 5xx; gateway (no `service` tag) 75 % 5xx | inventory 2 %; before 5 min |
| A3 OutboxBacklog | `outbox_pending` 150 for 6 min | 3 min over; exactly 100 |
| A3b OutboxStalled | oldest pending event 8 min old, 3 rows | 6 min; exactly 300 s; `NaN` (no outbox table) |
| A3c OutboxFailed | 1 FAILED row (immediately) | 0 rows; after the replay |
| A4 ConsumerLag | broker-side `kafka_consumergroup_lag_sum` 600 for 11 min (analytics-projections); still firing with one scrape missing; resolves 3 min after the lag drained | 6 min over; live group at 450; abandoned per-pod group `notification-ws-<pod>` at 900 |
| A5 DltMessages | +1 in `dlt_messages_total` (immediately) | pre-registered zero series; > 10 min after the last one |
| A6 SagaTimeouts | 4 timeouts within 15 min | 3 timeouts |

Both run in CI (`.github/workflows/ci.yml` job k8s-validate, `.github/scripts/ci-local.sh k8s`). A mutation check
(threshold 0.05 → 0.5, 100 → 1000) makes the A2/A3 tests fail, so the tests do discriminate; for A4, threshold
500 → 5000 and dropping the `notification-ws-.*` exclusion each fail the A4 tests (28.11.2026).

## 2. Live synthetic checks on the k3d stand (28.11.2026)

Driver: [`k8s/scripts/alerts-synthetic.sh`](../../scripts/alerts-synthetic.sh) `a1|a2|a3|a4|a5|a6` — induces the
fault, polls `/api/v1/alerts` every 15 s, prints the time from the fault to `firing`, restores the stand and waits
until the alert resolves; with Alertmanager deployed it also waits for the `[FIRING]` / `[RESOLVED]` mail in Mailpit. Stand: overlay `local`, `HTTP_PORT=8880` (see `k8s/README.md`); logs `~/stand-logs/alert-*.log`
on the build host.

| Alert | Fault induced (`alerts-synthetic.sh …`) | Firing after | Labels / value | Restore → resolved |
| :-- | :-- | --: | :-- | :-- |
| A1 ServiceDown | `a1 rfq`: `kubectl scale deploy/rfq --replicas=0` (06:22:39) | **182 s** (pending after ~50 s, `for: 2m`) | `app=rfq` | scale back to 1 → resolved 41 s |
| A2 HighErrorRate | `a2`: users scaled to 0 + 5 rps on the public `GET /companies/validate-tax-id` (06:34:47) | **349 s** (`rate[5m]` + `for: 5m`) | `app=gateway`, 5xx ratio 0.88; gateway answered 1 656 × 500, 52 × 422 (before the users pods were gone) | users back → resolved 318 s (5-min window) |
| A3 OutboxBacklog | `a3`: `kubectl scale sts/kafka --replicas=0` + 150 synthetic `PENDING` rows (topic `synthetic-a3`, no consumer) in `orders.outbox_events` (06:26:25) | **305 s** | `service=orders`, value 150 | Kafka back → all 150 rows `SENT`, resolved 40 s |
| A4 ConsumerLag | `a4`: `kubectl scale deploy/analytics --replicas=0` + 600 synthetic envelopes (`eventType` SyntheticA4, ignored by every consumer) into `inventory-events` (17:53:47) | **630 s** (`for: 10m`) | `consumergroup=analytics-projections` and `analytics-profit-marts`, `topic=inventory-events`, lag 600; the live groups of the topic (logistic, orders-saga, rfq, notification-*) at 0; 0 DLT messages | analytics back → lag 0, resolved 148 s; mails `[FIRING] A4 ConsumerLag (2)` 31 s after firing, `[RESOLVED]` at +298 s (group_interval 5 m) |
| A5 DltMessages | `a5`: one broken-JSON record into `order-events` (06:22:43) | **17 s** (`for: 0m`) | `topic=order-events`; `dlt_messages_total{service="billing-service"} = 1` (the other consumers of `order-events` skip unreadable records) | clears 10 min after the record |
| A6 SagaTimeouts | `a6`: billing scaled to 0, orders `NEXLIFY_ORDERS_INVOICINGTIMEOUT=1m`, one checkout as admin@baltyk.pl (06:42:55) | **503 s** (≈ 4 min until the order reached `INVOICING`, then 4 timeouts 1 min apart) | `increase(saga_timeouts_total{step="INVOICING"}[15m])` = 3.1–3.3 > 3 | billing back → the queued `IssueInvoice` commands were processed, order `AWAITING_PAYMENT`, then cancelled by the buyer (`CANCELLED`); override removed |

A1 under a rolling restart: the terminating pod of a `users` rollout was seen `up == 0` → `pending`; such a pod is
gone within its 40-s grace period, so the 2-min `for` keeps rollouts from firing. The first A2 run (old
`by (service)` rule, 06:26) also fired after ≈ 5 min 50 s, but without a `service` label (see below).

During A2 before the gateway fix below, 967 of 1 311 requests did not answer within curl's 5 s (one gateway pod
waited 30 s per request on the missing users endpoint).

### Rule changes the live checks forced

- **A1**: `up{job="nexlify-pods"} == 0` never fires for the documented check (`kubectl scale --replicas=0`):
  kubernetes_sd drops the target of a deleted pod and the `up` series just ends. The rule now also fires for an app
  that was scraped during the last hour and has no target left
  (`max by (app) (max_over_time(up[1h])) unless on (app) max by (app) (up)`); a rolling restart does not trigger it.
- **A2**: `by (service)` → `by (app)`. The gateway's metrics carry no `service` tag, so its 5xx were summed with
  every untagged series into one label-less ratio (the alert fired, but without saying which service).
- Gateway: `SPRING_CLOUD_GATEWAY_SERVER_WEBFLUX_HTTPCLIENT_CONNECTTIMEOUT=2000` (k8s `gateway-config`). With users
  scaled to 0, one of the two gateway pods held requests for 30 s (Netty's default connect timeout) before the 500;
  now ≤ 1 s.

### A4 ConsumerLag: broker-side lag (28.11.2026)

The first rule (`kafka_consumer_fetch_manager_records_lag_max`, reported by the consumer's own client) could not
fire for note 20 §7's check: a consumer scaled to 0 takes its series with it. The rule now reads kafka-exporter's
`kafka_consumergroup_lag_sum` (committed offset of the group vs. the end of each partition, summed per topic), which
keeps reporting the lag of an Empty group:

```promql
max by (consumergroup, topic) (max_over_time(kafka_consumergroup_lag_sum{consumergroup!~"notification-ws-.*"}[2m])) > 500   # for: 10m
```

Threshold and `for` are note 20 §5's (> 500 records for 10 min). What the live runs showed:

- **Per-pod broadcast groups.** `notification-ws-<pod>` (ADR-017: every notification pod reads everything for its
  own WebSocket sessions) is left behind Empty by every notification restart; its lag grows forever by design, so
  it is excluded (the stand already had one such group after a single restart).
- **Partitions without a committed offset count as unknown.** kafka-exporter reports `-1` for a partition the
  group never committed on and leaves it out of `lag_sum`. On the fresh stand only one of three partitions of
  `inventory-events` had an offset of analytics: 213 of 600 records counted, no alert (run 1, 17:33). The drill
  first sends 30 records while the consumer is up (all partitions committed), then stops it. On a used stand every
  partition of a busy topic is committed.
- **Missing scrapes.** kafka-exporter leaves a group out of an occasional scrape (1–2 of 40 samples per series in
  10 min on the stand); a live Prometheus marks the series stale, and the 10-min `for` restarted (run 2, 17:44:
  pending from 16:44:29 UTC, reset to 16:48:14). `max_over_time(…[2m])` bridges such gaps; the price is a resolve
  ≤ 2 min later.
- Side effects of the drill: none — the 600 envelopes are processed and ignored by every consumer (`dlt_messages_total`
  stays 0); A1 fires and mails for analytics too (scaled to 0 for > 2 min).

Log on the build host: `~/stand-logs/alert-a4.log` (runs 1/2: `alert-a4-run1.log`, `alert-a4-run2.log`).

## 3. Alert mails (Alertmanager → Mailpit)

Every alert of the live runs arrived in Mailpit (`alerts-synthetic.sh mail`, 28.11.2026, UTC):

```
2026-11-28T17:18:29 [RESOLVED] A1 ServiceDown (2) → oncall@nexlify.localhost      # rfq back (a1 rfq)
2026-11-28T17:13:29 [FIRING] A1 ServiceDown (1) → oncall@nexlify.localhost        # a1 rfq
2026-11-28T17:09:44 [RESOLVED] A4 ConsumerLag (2) → oncall@nexlify.localhost
2026-11-28T17:06:44 [RESOLVED] A1 ServiceDown (1) → oncall@nexlify.localhost      # analytics back after a4
2026-11-28T17:04:44 [FIRING] A4 ConsumerLag (2) → oncall@nexlify.localhost
2026-11-28T16:53:29 [RESOLVED] A2 HighErrorRate (1) → oncall@nexlify.localhost
2026-11-28T16:48:29 [FIRING] A2 HighErrorRate (1) → oncall@nexlify.localhost     # users 5xx in the first PERF-HPA run
2026-11-28T16:36:44 [FIRING] A1 ServiceDown (1) → oncall@nexlify.localhost       # analytics scaled to 0 (a4 run 1)
```

Dedicated check `alerts-synthetic.sh a1 rfq` (18:10:01 local): rfq scaled to 0 → A1 firing after 183 s → mail
`[FIRING] A1 ServiceDown (1)` in Mailpit 31 s later (`group_wait` 30 s, 214 s after the fault); rfq back → resolved,
`[RESOLVED]` mail 4 min 44 s later (`group_interval` 5 min — hence `MAIL_TIMEOUT` 360 s in the driver). Mailpit API
(`curl http://mail.nexlify.localhost:8880/api/v1/messages`): `From alertmanager@nexlify.localhost`,
`To oncall@nexlify.localhost`, snippet "1 alert for alertname=ServiceDown id=A1 … app = rfq …". The same Mailpit
also received the portal's own mails (e.g. `[Nexlify] Nowa faktura FV/2026/11/00508` after a checkout).

## 4. Outbox runbook (A3, A3b, A3c)

The relay never gives up on an event because the broker or its topic is unavailable: the row stays `PENDING` and goes
out by itself after recovery (A3b, and A3 above 100 rows, report the wait). `FAILED` (A3c) means the broker can never
accept this event, e.g. it is larger than `max.request.size`; later events of the same topic and key wait behind it.

```sql
\c nexlify_orders            -- the service's database (ADR-051)
SET search_path TO orders;   -- and its schema
SELECT seq, id, topic, message_key, event_type, status, attempts, last_error, created_at
FROM outbox_events WHERE status <> 'SENT' ORDER BY seq LIMIT 20;
-- after the cause is fixed: all FAILED events, or one
SELECT outbox_replay_failed();
SELECT outbox_replay_failed('<event id>');
```

A replayed event keeps its `eventId` and `seq`: consumers that already have it skip it, and it goes out before the later
events of its aggregate. Rows that were parked by a relay older than this rule may already have been overtaken: check
the aggregate's later `SENT` events before replaying those.
