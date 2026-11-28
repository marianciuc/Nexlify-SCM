# Monitoring: the six NFR-008 alerts (BL-43)

Prometheus v2.55.1 (kubernetes_sd over the pods of `nexlify`, job `nexlify-pods`) evaluates
[`files/alert-rules.yml`](files/alert-rules.yml) — A1–A6 of vault note 20 §5. Alertmanager is not deployed: the
alerts are read from Prometheus (`/alerts`, `/api/v1/alerts`) and Grafana; note 20 §7's "mail in Mailpit" step is
therefore not covered.

## 1. Unit tests (promtool)

[`files/alert-rules.test.yml`](files/alert-rules.test.yml): for every rule a series that breaks the threshold
longer than `for` (expects the alert with its labels and rendered annotations) and a near miss (below the threshold,
or still pending, or a different job) that must stay silent.

```bash
promtool check rules k8s/components/monitoring/files/alert-rules.yml   # SUCCESS: 6 rules found
promtool test rules  k8s/components/monitoring/files/alert-rules.test.yml   # SUCCESS
```

| Rule | Fires on | Stays silent on |
| :-- | :-- | :-- |
| A1 ServiceDown | `up == 0` for 2.5 min (rfq); app with no target left after scale-to-0 (rfq) | pending at 1 min; a pod replaced by a rolling restart; job `prometheus` |
| A2 HighErrorRate | orders 9.1 % 5xx; gateway (no `service` tag) 75 % 5xx | inventory 2 %; before 5 min |
| A3 OutboxBacklog | `outbox_pending` 150 for 6 min | 3 min over; exactly 100 |
| A4 ConsumerLag | lag 600 for 11 min | 6 min over; lag 450 |
| A5 DltMessages | +1 in `dlt_messages_total` (immediately) | pre-registered zero series; > 10 min after the last one |
| A6 SagaTimeouts | 4 timeouts within 15 min | 3 timeouts |

Both run in CI (`.github/workflows/ci.yml` job k8s-validate, `.github/scripts/ci-local.sh k8s`). A mutation check
(threshold 0.05 → 0.5, 100 → 1000) makes the A2/A3 tests fail, so the tests do discriminate.

## 2. Live synthetic checks on the k3d stand (28.11.2026)

Driver: [`k8s/scripts/alerts-synthetic.sh`](../../scripts/alerts-synthetic.sh) `a1|a2|a3|a5|a6` — induces the
fault, polls `/api/v1/alerts` every 15 s, prints the time from the fault to `firing`, restores the stand and waits
until the alert resolves. Stand: overlay `local`, `HTTP_PORT=8880` (see `k8s/README.md`); logs `~/stand-logs/alert-*.log`
on the build host.

| Alert | Fault induced (`alerts-synthetic.sh …`) | Firing after | Labels / value | Restore → resolved |
| :-- | :-- | --: | :-- | :-- |
| A1 ServiceDown | `a1 rfq`: `kubectl scale deploy/rfq --replicas=0` (06:22:39) | **182 s** (pending after ~50 s, `for: 2m`) | `app=rfq` | scale back to 1 → resolved 41 s |
| A2 HighErrorRate | `a2`: users scaled to 0 + 5 rps on the public `GET /companies/validate-tax-id` (06:34:47) | **349 s** (`rate[5m]` + `for: 5m`) | `app=gateway`, 5xx ratio 0.88; gateway answered 1 656 × 500, 52 × 422 (before the users pods were gone) | users back → resolved 318 s (5-min window) |
| A3 OutboxBacklog | `a3`: `kubectl scale sts/kafka --replicas=0` + 150 synthetic `PENDING` rows (topic `synthetic-a3`, no consumer) in `orders.outbox_events` (06:26:25) | **305 s** | `service=orders`, value 150 | Kafka back → all 150 rows `SENT`, resolved 40 s |
| A4 ConsumerLag | — | — | unit test only (below) | — |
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

### A4 ConsumerLag: unit-tested only

`kafka_consumer_fetch_manager_records_lag_max` is reported by the consumer's own client. Note 20 §7's check
(scale analytics to 0) removes the consumer together with its series, so the rule cannot fire for a *dead*
consumer — it only catches a live consumer that falls behind. Inducing that safely needs ≥ 500 records that a
consumer retries slowly for > 10 min (poison records × back-off 1+2+4 s per record), which floods the DLTs and
the logs; not done. Covering the dead-consumer case needs broker-side lag (e.g. kafka-exporter
`kafka_consumergroup_lag`) — open item.
