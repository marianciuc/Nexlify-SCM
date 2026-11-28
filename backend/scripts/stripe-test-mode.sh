#!/usr/bin/env bash
# BL-30: run billing against Stripe TEST mode and forward Stripe webhooks to it (run on the build host,
# `scripts/remote.sh ssh`, after `scripts/remote.sh up`). Refuses anything that is not an sk_test_ key.
#
#   backend/scripts/stripe-test-mode.sh          # restart billing with Stripe + run `stripe listen` (foreground)
#   backend/scripts/stripe-test-mode.sh off      # restart billing back on the FAKE gateway
#
# Prerequisites (owner, once):
#   1. Stripe account → Developers → API keys, *test mode* → copy the secret key sk_test_…
#   2. printf 'STRIPE_SECRET_KEY=sk_test_...\n' > ~/.nexlify-stripe.env && chmod 600 ~/.nexlify-stripe.env
#      (outside the repo; never commit it; the webhook secret is taken from `stripe listen` automatically)
#   3. Stripe CLI into $HOME/bin (no sudo):
#      curl -sL https://github.com/stripe/stripe-cli/releases/download/v1.21.8/stripe_1.21.8_linux_x86_64.tar.gz \
#        | tar -xz -C ~/bin stripe
# Then from the Mac: `scripts/remote.sh tunnel`, log in as purchaser@baltyk.pl / Demo1234!, pay an order with
# "Opłać teraz" → Stripe Checkout (test card 4242 4242 4242 4242, any future date, any CVC; 4000 0000 0000 0002 = declined).
# Evidence: `stripe listen` prints `checkout.session.completed [200]`, GET /api/v1/payments/{id} → SUCCEEDED,
# backend/.run/billing.log, Stripe Dashboard (test mode) → Payments / Events.
set -euo pipefail

BACKEND="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="${NEXLIFY_STRIPE_ENV:-$HOME/.nexlify-stripe.env}"
EVENTS=checkout.session.completed,checkout.session.async_payment_succeeded,checkout.session.async_payment_failed,checkout.session.expired,payment_intent.payment_failed,charge.refunded
FORWARD=localhost:8085/api/v1/billing/webhooks/stripe

if [[ "${1:-}" == "off" ]]; then
  env -u STRIPE_SECRET_KEY -u STRIPE_WEBHOOK_SECRET -u BILLING_PAYMENT_GATEWAY "$BACKEND/scripts/dev-up.sh" --no-build billing
  exit 0
fi

[[ -r "$ENV_FILE" ]] || { echo "missing $ENV_FILE (STRIPE_SECRET_KEY=sk_test_…), see the header of this script" >&2; exit 1; }
set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a
[[ "${STRIPE_SECRET_KEY:-}" == sk_test_* ]] || { echo "STRIPE_SECRET_KEY must be a TEST key (sk_test_…)" >&2; exit 1; }
command -v stripe >/dev/null || { echo "stripe CLI not on PATH (install into ~/bin, see header)" >&2; exit 1; }

# The signing secret of `stripe listen` is stable per account + device; read it without printing it.
STRIPE_WEBHOOK_SECRET="$(stripe listen --api-key "$STRIPE_SECRET_KEY" --print-secret)"
[[ "$STRIPE_WEBHOOK_SECRET" == whsec_* ]] || { echo "stripe listen --print-secret did not return a whsec_ secret" >&2; exit 1; }
export STRIPE_SECRET_KEY STRIPE_WEBHOOK_SECRET BILLING_PAYMENT_GATEWAY=stripe

echo "restarting billing on the Stripe gateway (test mode)…"
"$BACKEND/scripts/dev-up.sh" --no-build billing

echo "forwarding Stripe test events → $FORWARD (Ctrl-C to stop; then '$0 off')"
exec stripe listen --api-key "$STRIPE_SECRET_KEY" --events "$EVENTS" --forward-to "$FORWARD"
