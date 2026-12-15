#!/usr/bin/env bash
# Synthetic checks of the six NFR-008 alerts on the k3d stand (vault note 20 §7, BL-43). Each check induces one
# failure, polls Prometheus /api/v1/alerts until the alert is `firing` (prints the time from the fault), then restores
# the stand and waits until the alert is gone. With Alertmanager deployed (component monitoring) every check then also
# waits for the alert's mail in Mailpit (FIRING and RESOLVED, note 20 §7). Unit tests of the same rules: promtool
# test rules k8s/components/monitoring/files/alert-rules.test.yml (no stand needed).
#
#   k8s/scripts/alerts-synthetic.sh alerts               alerts Prometheus currently holds (name, state, labels)
#   k8s/scripts/alerts-synthetic.sh a1 [deploy]          A1 ServiceDown: deploy (rfq) scaled to 0, then back
#   k8s/scripts/alerts-synthetic.sh a2                   A2 HighErrorRate: users scaled to 0 + 5 rps on the public
#                                                        GET /companies/validate-tax-id → gateway answers 5xx
#   k8s/scripts/alerts-synthetic.sh a3                   A3 OutboxBacklog: Kafka scaled to 0, 150 synthetic outbox rows
#                                                        (topic synthetic-a3, no consumer) in orders → Kafka back, drained
#   k8s/scripts/alerts-synthetic.sh a4 [deploy]          A4 ConsumerLag: deploy (analytics) scaled to 0, A4_RECORDS (600)
#                                                        synthetic envelopes (eventType SyntheticA4, ignored by every
#                                                        consumer) into A4_TOPIC (inventory-events) → broker-side lag of
#                                                        its groups > 500 for 10 min → scale back, lag drains, resolved
#   k8s/scripts/alerts-synthetic.sh a5                   A5 DltMessages: one broken-JSON record into order-events
#   k8s/scripts/alerts-synthetic.sh a6                   A6 SagaTimeouts: billing scaled to 0, invoicing-timeout 1m on
#                                                        orders, one checkout (password login, see `login`) → restore
#   k8s/scripts/alerts-synthetic.sh login on|off         password login on users (NEXLIFY_AUTH_PASSWORDLOGIN_ENABLED;
#                                                        ADR-022 keeps it off on the stand — on only for k6 / a6)
#   k8s/scripts/alerts-synthetic.sh mail                 alert mails Alertmanager delivered to Mailpit (/api/v1/messages)
#   k8s/scripts/alerts-synthetic.sh checkout             one order as admin@baltyk.pl (password login on), prints its id
#
# Env: HTTP_PORT (Traefik host port, 80), FIRE_TIMEOUT (seconds to wait for firing, 900), MAIL_TIMEOUT (seconds to
# wait for a mail, 360), NS (nexlify).
set -euo pipefail
NS="${NS:-nexlify}"
HTTP_PORT="${HTTP_PORT:-80}"
API="http://api.nexlify.localhost$([ "$HTTP_PORT" = 80 ] || echo ":$HTTP_PORT")/api/v1"
FIRE_TIMEOUT="${FIRE_TIMEOUT:-900}"
MAIL_TIMEOUT="${MAIL_TIMEOUT:-360}"   # RESOLVED mails wait for group_interval (5 min)
MAILPIT="http://mail.nexlify.localhost$([ "$HTTP_PORT" = 80 ] || echo ":$HTTP_PORT")"
k() { kubectl -n "$NS" "$@"; }
log() { printf '[alerts %s] %s\n' "$(date +%T)" "$*"; }

prom() {  # prom <path?query> — Prometheus HTTP API from inside its pod
  k exec deploy/prometheus -- wget -qO- "http://localhost:9090$1"
}

alerts() {  # one line per alert: name state activeAt labels
  prom /api/v1/alerts | python3 -c '
import json, sys
for a in json.load(sys.stdin)["data"]["alerts"]:
    l = {k: v for k, v in a["labels"].items() if k not in ("severity", "nfr")}
    print(l.pop("alertname"), a["state"], a.get("activeAt", "")[:19], json.dumps(l, sort_keys=True), a.get("value", ""))'
}

# wait_state <alertname> <firing|gone> [label=value] — prints seconds since T0
wait_state() {
  local name="$1" want="$2" match="${3:-}" deadline=$((SECONDS + FIRE_TIMEOUT)) line
  while [ $SECONDS -lt $deadline ]; do
    line=$(alerts | awk -v n="$name" '$1 == n' | grep -F -- "${match:+\"${match%%=*}\": \"${match#*=}\"}" || true)
    if [ "$want" = firing ] && grep -q ' firing ' <<<"$line"; then
      log "$name FIRING after $((SECONDS - T0)) s: $line"; wait_mail FIRING "$name"; return 0
    fi
    if [ "$want" = gone ] && [ -z "$line" ]; then log "$name resolved after $((SECONDS - T0)) s"; wait_mail RESOLVED "$name"; return 0; fi
    [ -n "$line" ] && log "  $line"
    sleep 15
  done
  log "$name: not $want after ${FIRE_TIMEOUT} s"; return 1
}

mails() {  # Mailpit messages, newest first: created subject (to)
  curl -sf -m 10 "$MAILPIT/api/v1/messages?limit=${1:-50}" | python3 -c '
import json, sys
for m in json.load(sys.stdin).get("messages", []):
    print(m["Created"][:19], m["Subject"], "→", ",".join(t["Address"] for t in m.get("To") or []))'
}

# wait_mail <FIRING|RESOLVED> <alertname>: the Alertmanager mail of that alert in Mailpit (skipped without Alertmanager)
wait_mail() {
  local status="$1" name="$2" deadline=$((SECONDS + MAIL_TIMEOUT)) hit
  k get deploy alertmanager >/dev/null 2>&1 || return 0
  while [ $SECONDS -lt $deadline ]; do
    hit=$(mails 50 | grep -F "[$status]" | grep -F " $name " | awk -v t="$MAIL_SINCE" 'substr($0,1,19) >= t' | head -1 || true)
    if [ -n "$hit" ]; then log "mail in Mailpit after $((SECONDS - T0)) s: $hit"; return 0; fi
    sleep 10
  done
  log "no [$status] $name mail in Mailpit after ${MAIL_TIMEOUT} s"; return 1
}

login() {
  local old i code ok=0
  old=$(k get pods -l app.kubernetes.io/name=users -o name)
  case "$1" in
    on)  k set env deploy/users NEXLIFY_AUTH_PASSWORDLOGIN_ENABLED=true ;;
    off) k set env deploy/users NEXLIFY_AUTH_PASSWORDLOGIN_ENABLED- ;;
    *) echo "login on|off" >&2; return 2 ;;
  esac
  k rollout status deploy/users --timeout=300s
  # The old pod keeps answering until it is gone (preStop + graceful shutdown, and the gateway's pooled connections
  # still reach it): wait for its deletion, then for 3 probes in a row with the new behaviour
  # (off: 404 AUTH_PASSWORD_LOGIN_DISABLED; on: anything else — a wrong password answers 401).
  # shellcheck disable=SC2086
  [ -z "$old" ] || k wait --for=delete $old --timeout=120s >/dev/null 2>&1 || true
  for i in $(seq 1 40); do
    code=$(curl -s -o /dev/null -m 5 -w '%{http_code}' -H 'Content-Type: application/json' \
      -d '{"email":"nobody@nexlify.localhost","password":"x"}' "$API/auth/login" || true)
    if { [ "$1" = off ] && [ "$code" = 404 ]; } || { [ "$1" = on ] && [ "$code" != 404 ] && [ "$code" != 000 ]; }; then
      ok=$((ok + 1)); [ $ok -ge 3 ] && { log "password login $1 (probe answered $code)"; return 0; }
    else ok=0; fi
    sleep 2
  done
  log "password login $1: still answering $code"; return 1
}

a1() {
  local d="${1:-rfq}" n
  n=$(k get deploy "$d" -o jsonpath='{.spec.replicas}')
  log "A1: scale deploy/$d $n → 0"; T0=$SECONDS
  k scale deploy "$d" --replicas=0
  wait_state ServiceDown firing "app=$d" || true
  log "A1: restore deploy/$d → $n"; T0=$SECONDS
  k scale deploy "$d" --replicas="$n"; k rollout status deploy "$d" --timeout=300s
  wait_state ServiceDown gone "app=$d"
}

a2() {
  local n i pid
  n=$(k get deploy users -o jsonpath='{.spec.replicas}')
  log "A2: scale deploy/users → 0, 5 rps on GET $API/companies/validate-tax-id"; T0=$SECONDS
  k scale deploy users --replicas=0
  ( for i in $(seq 1 $((FIRE_TIMEOUT * 5))); do
      curl -s -o /dev/null -m 5 -w '%{http_code}\n' "$API/companies/validate-tax-id?nip=8510005479" &
      sleep 0.2
    done; wait ) > "${TMPDIR:-/tmp}/a2-codes.txt" 2>&1 &
  pid=$!
  wait_state HighErrorRate firing "app=gateway" || true
  kill "$pid" 2>/dev/null || true; pkill -P "$pid" 2>/dev/null || true
  log "A2: gateway answers: $(sort "${TMPDIR:-/tmp}/a2-codes.txt" | uniq -c | tr '\n' ' ')"
  log "A2: restore deploy/users → $n"; T0=$SECONDS
  k scale deploy users --replicas="$n"; k rollout status deploy users --timeout=300s
  wait_state HighErrorRate gone "app=gateway"
}

psql_orders() {  # SQL as the orders role (search_path = orders)
  k exec -i postgres-0 -- sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" psql -q -v ON_ERROR_STOP=1 -U postgres -d nexlify_orders' <<<"SET search_path TO orders; $1"
}

kafka_topics() { k exec kafka-0 -- /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 "$@"; }

a3() {
  # auto.create.topics.enable=false (F-25): the drill's own topic must exist before the relay publishes to it
  kafka_topics --create --if-not-exists --topic synthetic-a3 --partitions 1 --replication-factor 1
  log "A3: scale sts/kafka → 0, 150 synthetic outbox rows in orders.outbox_events (topic synthetic-a3)"; T0=$SECONDS
  k scale sts kafka --replicas=0
  k wait --for=delete pod/kafka-0 --timeout=120s || true
  psql_orders "INSERT INTO outbox_events (id, aggregate_type, aggregate_id, topic, message_key, event_type, payload)
    SELECT gen_random_uuid(), 'Synthetic', gen_random_uuid(), 'synthetic-a3', 'a3', 'SyntheticA3',
           jsonb_build_object('synthetic', 'A3 OutboxBacklog drill', 'n', g) FROM generate_series(1, 150) g;
    SELECT status, count(*) FROM outbox_events WHERE topic = 'synthetic-a3' GROUP BY status;"
  wait_state OutboxBacklog firing "service=orders" || true
  log "A3: restore sts/kafka → 1"; T0=$SECONDS
  k scale sts kafka --replicas=1; k rollout status sts kafka --timeout=300s
  wait_state OutboxBacklog gone "service=orders"
  psql_orders "SELECT status, count(*) FROM outbox_events WHERE topic = 'synthetic-a3' GROUP BY status;"
  kafka_topics --delete --topic synthetic-a3 || true
}

lag() {  # broker-side lag of the groups on a topic, as Prometheus sees it (kafka-exporter)
  prom "/api/v1/query?query=kafka_consumergroup_lag_sum%7Btopic%3D%22$1%22%7D" | python3 -c '
import json, sys
r = json.load(sys.stdin)["data"]["result"]
print(" ".join(x["metric"]["consumergroup"] + "=" + x["value"][1] for x in sorted(r, key=lambda x: x["metric"]["consumergroup"])))'
}

envelopes() {  # envelopes <count> <topic>: envelope v1 records with OutboxRelay's headers, eventType SyntheticA4
  # (unknown to every consumer → ignored, no DLT)
  COUNT="$1" python3 -c '
import json, os, uuid, datetime
now = datetime.datetime.now(datetime.timezone.utc).isoformat().replace("+00:00", "Z")
for i in range(int(os.environ["COUNT"])):
    eid, agg = str(uuid.uuid4()), str(uuid.uuid4())
    env = {"eventId": eid, "eventType": "SyntheticA4", "eventVersion": 1, "occurredAt": now, "producer": "alerts-synthetic",
           "aggregateType": "Synthetic", "aggregateId": agg, "correlationId": str(uuid.uuid4()), "causationId": None,
           "tenantId": None, "payload": {"drill": "A4 ConsumerLag", "n": i}}
    print(f"eventType:SyntheticA4,eventId:{eid}\t{agg}\t{json.dumps(env)}")' |
    k exec -i kafka-0 -- /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic "$2" \
      --property parse.headers=true --property parse.key=true --property key.separator=$'\t'
}

a4() {
  local d="${1:-analytics}" topic="${A4_TOPIC:-inventory-events}" count="${A4_RECORDS:-600}" group="${A4_GROUP:-analytics-projections}" n i
  n=$(k get deploy "$d" -o jsonpath='{.spec.replicas}')
  # The broker knows a group's lag on a partition only once the group committed an offset there (kafka-exporter
  # reports -1 and leaves the partition out of lag_sum otherwise; a fresh stand may have had no event on the topic
  # yet — first run: only 1 of 3 partitions counted, 213 of 600). 30 records first (random keys → every partition),
  # consumed while the consumer is still up, until no partition of the group reports -1.
  envelopes 30 "$topic"
  for i in $(seq 1 18); do
    prom "/api/v1/query?query=min(kafka_consumergroup_lag%7Btopic%3D%22$topic%22,consumergroup%3D%22$group%22%7D)" |
      grep -q '"0"\]' && break
    sleep 10
  done
  log "A4: lag before: $(lag "$topic")"
  log "A4: scale deploy/$d $n → 0, then $count synthetic envelopes into $topic"; T0=$SECONDS
  k scale deploy "$d" --replicas=0
  k wait --for=delete pod -l "app.kubernetes.io/name=$d" --timeout=120s || true
  envelopes "$count" "$topic"
  log "A4: produced $count records; lag now: $(lag "$topic")"
  wait_state ConsumerLag firing "consumergroup=$group" || true
  log "A4: lag at firing: $(lag "$topic")"
  log "A4: restore deploy/$d → $n"; T0=$SECONDS
  k scale deploy "$d" --replicas="$n"; k rollout status deploy "$d" --timeout=300s
  wait_state ConsumerLag gone "consumergroup=$group"
  log "A4: lag after: $(lag "$topic")"
  prom '/api/v1/query?query=sum%20by%20(service,topic)%20(dlt_messages_total%3E0)' | python3 -c '
import json, sys
r = json.load(sys.stdin)["data"]["result"]
print("  dlt_messages_total > 0:", [(x["metric"], x["value"][1]) for x in r] or "none")'
}

a5() {
  log "A5: one broken-JSON record into order-events"; T0=$SECONDS
  printf 'synthetic-a5:{"synthetic": "A5 DltMessages drill", broken\n' | k exec -i kafka-0 -- /opt/kafka/bin/kafka-console-producer.sh \
    --bootstrap-server localhost:9092 --topic order-events --property parse.key=true --property key.separator=:
  wait_state DltMessages firing "topic=order-events" || true
  prom '/api/v1/query?query=sum%20by%20(service,topic)%20(dlt_messages_total%3E0)' | python3 -c '
import json, sys
for r in json.load(sys.stdin)["data"]["result"]: print("  dlt_messages_total", r["metric"], r["value"][1])'
}

checkout_one() {  # places one order as admin@baltyk.pl (password login must be on); prints its id
  API="$API" python3 - <<'PY'
import json, os, urllib.request, uuid
api = os.environ["API"]
def call(method, path, body=None, token=None):
    req = urllib.request.Request(api + path, method=method, data=None if body is None else json.dumps(body).encode())
    req.add_header("Content-Type", "application/json")
    if token: req.add_header("Authorization", "Bearer " + token)
    if method == "POST": req.add_header("Idempotency-Key", str(uuid.uuid4()))
    with urllib.request.urlopen(req, timeout=30) as r: return json.load(r)
s = call("POST", "/auth/login", {"email": "admin@baltyk.pl", "password": "Demo1234!"})
t, own = s["access_token"], s["user"]["companyId"]
locs = [l for l in call("GET", "/companies/me/locations", token=t) if l.get("hasGeo")]
loc = (next((l for l in locs if l["kind"] == "DEFAULT"), None) or locs[0])["id"]
cat = call("GET", "/catalog/master-products", token=t)
offer = next(o for p in cat["items"] if p["status"] == "ACTIVE" for o in p.get("offers", [])
             if o["status"] == "ACTIVE" and o["seller"]["id"] != own and (o.get("stock") or 0) >= 20 * max(o.get("moq") or 1, o.get("step") or 1))
lines = [{"offerId": offer["id"], "quantity": max(offer.get("moq") or 1, offer.get("step") or 1)}]
q = call("POST", "/checkout/quote", {"locationId": loc, "lines": lines}, t)["quotes"]
res = call("POST", "/checkout", {"locationId": loc, "lines": lines, "windows": {x["sellerId"]: x["defaultWindowId"] for x in q},
                                 "quoteIds": [x["quoteId"] for x in q], "acceptChangedQuote": True}, t)
for o in res["orders"]: print(o["id"], o.get("orderNumber", ""))
PY
}

a6() {
  local nb
  nb=$(k get deploy billing -o jsonpath='{.spec.replicas}')
  log "A6: scale deploy/billing → 0, orders NEXLIFY_ORDERS_INVOICINGTIMEOUT=1m, one checkout"
  k scale deploy billing --replicas=0
  k set env deploy/orders NEXLIFY_ORDERS_INVOICINGTIMEOUT=1m; k rollout status deploy/orders --timeout=300s
  T0=$SECONDS
  checkout_one | tee "${TMPDIR:-/tmp}/a6-orders.txt"
  wait_state SagaTimeouts firing || true
  prom '/api/v1/query?query=sum%20by%20(step)%20(increase(saga_timeouts_total%5B15m%5D))' | python3 -c '
import json, sys
for r in json.load(sys.stdin)["data"]["result"]: print("  increase(saga_timeouts_total[15m])", r["metric"], r["value"][1])'
  log "A6: restore billing → $nb, orders without the override"
  k set env deploy/orders NEXLIFY_ORDERS_INVOICINGTIMEOUT-
  k scale deploy billing --replicas="$nb"
  k rollout status deploy/orders --timeout=300s; k rollout status deploy/billing --timeout=300s
}

cmd="${1:-alerts}"; shift || true
T0=$SECONDS
MAIL_SINCE=$(date -u +%Y-%m-%dT%H:%M:%S)   # Mailpit `Created` is UTC; only mails of this run count
case "$cmd" in
  alerts) alerts ;;
  login) login "$@" ;;
  a1) a1 "$@" ;;
  a2) a2 ;;
  a3) a3 ;;
  a4) a4 "$@" ;;
  mail) mails "${1:-50}" ;;
  checkout) checkout_one ;;
  a5) a5 ;;
  a6) a6 ;;
  *) sed -n '2,30p' "$0"; exit 2 ;;
esac
