# WS-8 Payments Implementation Plan

Spec: `docs/superpowers/specs/2026-12-14-ws8-payments-design.md`. Heavy work only through `scripts/remote.sh`; commits on the Mac; no push.

1. **billing migration `V10__ws8_payments.sql`** — `connected_accounts`, `seller_transfers`, `seller_payouts`, `subscription_checkouts`,
   `financing_agreements`; `payments.method` accepts `FINANCING`.
2. **Gateway port** — new methods on `PaymentGateway` (+ records), `StripePaymentGateway` (Connect, transfers, reversals, subscription
   Checkout, `transfer_group`), `FakePaymentGateway`; `StripeWebhookVerifier` accepts several secrets; `WebhookEventHandler` port in `payment`.
3. **`billing.connect`** — `ConnectService` (onboarding/status/simulate), `TransferService` (+ `CommissionShare`, events from payment),
   `TransferJobs`, `ConnectWebhookHandler`; `payment` publishes `PaymentSettled` / `PaymentRefunded`.
4. **`billing.subscription`** — `SubscriptionCheckoutService`, handler for Checkout/invoice/subscription events, `UsersSubscriptionClient`.
5. **`billing.financing`** — `FinancingPartnerPort`, `SimulatedFinancingPartner`, `FinancingService`, `FinancingJobs`, controllers.
6. **SellerFinanceService** — real transfers/payouts, forecast only for STRIPE payments without transfer.
7. **users** — `POST /companies/me/subscription/checkout`, internal activate, `upgrade-requires-payment` flag, error code `PLAN_PAYMENT_REQUIRED`.
8. **Gateway** — public webhook route narrowed to the exact path.
9. **Tests** — unit, WireMock for Stripe HTTP, IT; `liveTest` (`StripeConnectLiveTest`); JaCoCo includes for the new packages.
10. **Contracts** — error codes, frozen OpenAPI (billing, users), events note.
11. **Frontend** — `api/billing/connect.ts`, `financing.ts`, `subscription-payment.ts`; seller «Płatności» screen, finance payouts,
    pay dialog financing option, subscription payment; locales pl/en/ru.
12. **E2E** — `real-backend-e21-payments.spec.ts`, `real-backend-e22-financing.spec.ts`; regression e01, e18, e19, e20.
13. **Gates and vault** — `check billing users Gateway`, `ci frontend`, contracts scripts, notes 26 and 61.
