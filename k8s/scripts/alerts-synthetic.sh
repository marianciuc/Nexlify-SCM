#!/usr/bin/env bash
# Synthetic checks of the six NFR-008 alerts on the k3d stand (vault note 20 §7, BL-43). Each check induces one
# failure, polls Prometheus /api/v1/alerts until the alert is `firing` (prints the time from the fault), then restores
# the stand and waits until the alert is gone. Unit tests of the same rules: promtool test rules
# k8s/components/monitoring/files/alert-rules.test.yml (no stand needed).
#
#   k8s/scripts/alerts-synthetic.sh alerts               alerts Prometheus currently holds (name, state, labels)
#   k8s/scripts/alerts-synthetic.sh a1 [deploy]          A1 ServiceDown: deploy (rfq) scaled to 0, then back
#   k8s/scripts/alerts-synthetic.sh a2                   A2 HighErrorRate: users scaled to 0 + 5 rps on the public
#                                                        GET /companies/validate-tax-id → gateway answers 5xx
#   k8s/scripts/alerts-synthetic.sh a3                   A3 OutboxBacklog: Kafka scaled to 0, 150 synthetic outbox rows
#                                                        (topic synthetic-a3, no consumer) in orders → Kafka back, drained
#   k8s/scripts/alerts-synthetic.sh a5                   A5 DltMessages: one broken-JSON record into order-events
#   k8s/scripts/alerts-synthetic.sh a6                   A6 SagaTimeouts: billing scaled to 0, invoicing-timeout 1m on
#                                                        orders, one checkout (password login, see `login`) → restore
#   k8s/scripts/alerts-synthetic.sh login on|off         password login on users (NEXLIFY_AUTH_PASSWORDLOGIN_ENABLED;
#                                                        ADR-022 keeps it off on the stand — on only for k6 / a6)
# A4 ConsumerLag has no live check here: the lag metric is reported by the consumer itself, so a stopped consumer
# (note 20 §7: scale analytics to 0) takes its series with it — see k8s/components/monitoring/README.md.
#
# Env: HTTP_PORT (Traefik host port, 80), FIRE_TIMEOUT (seconds to wait for firing, 900), NS (nexlify).
set -euo pipefail
NS="${NS:-nexlify}"
HTTP_PORT="${HTTP_PORT:-80}"
API="http://api.nexlify.localhost$([ "$HTTP_PORT" = 80 ] || echo ":$HTTP_PORT")/api/v1"
FIRE_TIMEOUT="${FIRE_TIMEOUT:-900}"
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
      log "$name FIRING after $((SECONDS - T0)) s: $line"; return 0
    fi
    if [ "$want" = gone ] && [ -z "$line" ]; then log "$name resolved after $((SECONDS - T0)) s"; return 0; fi
    [ -n "$line" ] && log "  $line"
    sleep 15
  done
  log "$name: not $want after ${FIRE_TIMEOUT} s"; return 1
}

login() {
  case "$1" in
    on)  k set env deploy/users NEXLIFY_AUTH_PASSWORDLOGIN_ENABLED=true ;;
    off) k set env deploy/users NEXLIFY_AUTH_PASSWORDLOGIN_ENABLED- ;;
    *) echo "login on|off" >&2; return 2 ;;
  esac
  k rollout status deploy/users --timeout=300s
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
  k exec -i postgres-0 -- sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" psql -q -v ON_ERROR_STOP=1 -U postgres -d nexlify' <<<"SET search_path TO orders; $1"
}

a3() {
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
case "$cmd" in
  alerts) alerts ;;
  login) login "$@" ;;
  a1) a1 "$@" ;;
  a2) a2 ;;
  a3) a3 ;;
  a5) a5 ;;
  a6) a6 ;;
  *) sed -n '2,22p' "$0"; exit 2 ;;
esac
