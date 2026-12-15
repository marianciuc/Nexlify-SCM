# Topic `order-events` (owner: orders) + shared envelope/saga conventions

Source: vault note 06 §3–4 (catalog v1 + edition 2), note 08 §3/§5, flows 40/41/42. Owner lane: **orders**.
The command topics orders writes are in `inventory-commands.md`, `billing-commands.md`, `logistics-commands.md`
(same folder). Each of those files also lists the **replies orders expects** on `inventory-events`, `billing-events`,
`logistics-events` — participant lanes, please emit exactly these eventTypes/fields.

## 0. Conventions shared by every topic/command (binding)

- **Envelope**: `platform-commons` `EventEnvelope` v1, written only via `OutboxWriter` in the business transaction:
  `{eventId, eventType, eventVersion, occurredAt, producer, aggregateType, aggregateId, correlationId, causationId, tenantId, payload}`.
  Message value = the envelope JSON (string), **key = `aggregateId`**. For everything that belongs to an order
  (all commands + all replies) `aggregateId = orderId` and `aggregateType = "Order"` → per-order ordering.
- Consumers dispatch on envelope `eventType`, dedupe with `IdempotentConsumer.runOnce(eventId, <group>)`,
  ignore unknown eventTypes and unknown fields (`FAIL_ON_UNKNOWN_PROPERTIES=false`).
- `uuid` = string UUID; `ts` = ISO-8601 UTC instant (`2026-05-14T09:30:00Z`); `date` = `YYYY-MM-DD`.
- `money` = `{"amount": "1234.50", "currency": "PLN"}` (decimal **string**, 2 dp). Net unless the field says `Gross`.
- `vatRate` = percent points as a JSON number (`23`), not a fraction.
- Order lines are identified by **`offerId`** (edition 2). `productId` (= master product id) and `sku` are informational
  and may be `null`.
- `causationId` of a reply = `eventId` of the command it answers (commons does this automatically when the reply is
  written inside `IdempotentConsumer.runOnce`).
- Commands are **idempotent at the participant** by natural key (given per command). Orders may resend a command
  after a saga timeout with a **new eventId** but the same natural key.
- Consumer group of orders: `orders-saga`.
- `envelope.producer` = the producer's `spring.application.name`, which is not uniform: `orders`, `users`, `logistic`,
  `inventory-service`, `billing-service`, `rfq-service`, `integration-service`, `analytics-service`. Consumers must not
  dispatch on `producer` (topic + `eventType` identify an event); the schemas pin the exact value per topic.
- Machine-readable contract: `schemas/*.schema.json` (generated from the Java producers, `schemas/README.md`).

## 1. Saga in one table (orchestrator: orders)

| Step (saga.step) | Order status after | Command sent (topic) | Waits for | Timeout → action |
|---|---|---|---|---|
| RESERVING | SUBMITTED | `ReserveStock` (inventory-commands) | `StockReserved` / `StockReservationFailed` | 5 min → resend ×3, then CANCELLED + `ReleaseReservation` |
| INVOICING | RESERVED | `IssueInvoices` (billing-commands) | `InvoiceIssued` for every kind in `expectedInvoiceKinds` | 5 min → resend (billing idempotent by orderId+kind), then alert |
| AWAITING_PAYMENT | AWAITING_PAYMENT / PAYMENT_FAILED | — (buyer pays in billing) | `OrderPaymentCompleted` | 48 h → CANCELLED{PAYMENT_TIMEOUT}: `ReleaseReservation`, `CancelInvoices`, `RefundPayment` if paid > 0 |
| FULFILLING | PAID → IN_PROCESSING (automatic) | `ConfirmReservation` (inventory-commands) + `CreateShipments` (logistics-commands) | `ShipmentsCreated`, then `ShipmentPickedUp` for every shipment | window.to + 24 h → alert only |
| IN_DELIVERY | SHIPPED | `ConsumeStock` per picked-up shipment | `ShipmentDelivered` for every shipment | window.to + 48 h → alert only |
| CLOSING | DELIVERED | — | buyer confirm / dispute | 72 h → COMPLETED (`OrderCompleted`) |
| COMPENSATING | CANCELLED | compensations | replies | 10 min → resend, then DONE |
| DONE | terminal | — | — | — |

Late events (order already CANCELLED): `StockReserved` → orders sends `ReleaseReservation`; `InvoiceIssued` → `CancelInvoices`;
`ShipmentPickedUp` → dispute `CANCELLED_IN_TRANSIT`; others are logged and ignored. A late `PaymentReceived` /
`OrderPaymentCompleted` needs no command: billing refunds that money when it handles `CancelInvoices`.

## 2. Events on `order-events` (producer: orders, key = orderId)

Every payload starts with `orderId*`, `orderNumber*`, `buyerCompanyId*`, `sellerCompanyId*` and `deliveryMode`
(`SagaMessages.base`), also where a row below does not repeat them. Enumerations of free-text `reason` fields are informative: the code
writes the reason as a string and may add values, consumers must treat unknown values as "other".

| eventType | When | payload |
|---|---|---|
| `OrderSubmitted` | order created in SUBMITTED (checkout, RFQ, import) | `orderId*`, `orderNumber*`, `checkoutGroupId`, `buyerCompanyId*`, `sellerCompanyId*`, `buyerName`, `sellerName`, `deliveryCity` (display snapshot, e.g. the warehouse picking queue), `source*` (`CHECKOUT\|IMPORT\|RFQ`), `lines*[{offerId*, productId, sku, name, qty*, unitPriceNet*: money, vatRate*, lineNet*: money, priceSource*, masterProductId, categoryId, unit, commissionRatePct: number, commissionNet: money, unitCostEstimateNet: money}]`, `goodsNet*: money`, `deliveryPriceNet*: money`, `commissionNet*: money`, `totalGross*: money`, `deliveryWindow*{from: ts, to: ts}`, `deliveryLocationId*`, `riskTier`, `rfqAwardId` (set for `source = RFQ`), `rfqId` |
| `OrderStatusChanged` | every FSM transition | `orderId*`, `orderNumber*`, `from` (null for creation), `to*`, `reason`, `changedBy` (userId or `SYSTEM`), `buyerCompanyId*`, `sellerCompanyId*`, `at*: ts` |
| `OrderCancelled` | terminal cancel (CANCELLED / CANCELLED_OUT_OF_STOCK) | `orderId*`, `orderNumber*`, `buyerCompanyId*`, `sellerCompanyId*`, `reason*: string` (informative: `BUYER\|SELLER\|PAYMENT_TIMEOUT\|OUT_OF_STOCK\|RESERVATION_TIMEOUT\|MODERATOR\|RISK_REJECTED\|COMPANY_BLOCKED`), `refundRequired*: bool`, `rfqAwardId` (RFQ orders) |
| `OrderDisputed` | dispute opened (buyer or system) | `orderId*`, `disputeId*`, `disputeNumber*`, `buyerCompanyId*`, `sellerCompanyId*`, `reason*`, `openedBy*` (`BUYER\|SYSTEM`), `claimedAmount: money` (gross) |
| `OrderDisputeResolved` | moderator decision | `orderId*`, `disputeId*`, `decision*` (`ACCEPT\|CREDIT\|REFUND`), `amountGross: money` |
| `OrderCompleted` | DELIVERED/DISPUTED → COMPLETED | `orderId*`, `buyerCompanyId*`, `sellerCompanyId*`, `completedAt*: ts`, `onTime*: bool`, `inFull*: bool`, `leadTimeHours*: number`, `goodsNet*: money`, `commissionNet*: money` |
| `OrderRiskReviewRequested` | RiskPolicy → MANUAL_REVIEW (order stays DRAFT) | `orderId*`, `reviewId*`, `buyerCompanyId*`, `tier` (buyer risk tier), `rules*[string]` (`R1`…`R8`), `reasons[string]` (= `rules`, the vault 36 §6 name), `amountGross*: money` |
| `OrderRiskReviewDecided` | finance approves/rejects | `orderId*`, `reviewId*`, `decision*` (`APPROVE\|REJECT`, vault 36 §6: `POST /risk/reviews/{id}/approve\|reject`; 24 h without a decision → `REJECT` by `SYSTEM`), `decidedBy` (userId or `SYSTEM`) |

Consumers: notification, analytics, integration (and billing may use `OrderCompleted.commissionNet`).

**Additive line snapshots (2026-11-26, vault 35 §10, BL-52 follow-up; `eventVersion` stays 1 — fields are only added,
consumers ignore unknown fields):** `OrderSubmitted.lines[]` carries `masterProductId`, `categoryId` (leaf category of
the master product at T1, null when inventory did not send it), `unit`, `commissionRatePct` (percent points, e.g. `3`),
`commissionNet` (line commission snapshot; Σ lines = root `commissionNet`) and `unitCostEstimateNet` (seller's unit
cost estimate at T1, **cost data** — analytics profit marts only; never show it to buyers, note 35 §12). The same line
shape is used for every source (CHECKOUT, IMPORT, RFQ; RFQ lines take category/cost from the catalog when known).

**Additive delivery mode (WS-6 §5.13, `eventVersion` stays 1, not required):** every `order-events` payload carries
`deliveryMode` (`PLATFORM\|SELLER`). `SELLER` = "Dostawa własna": the seller's own fleet carries the order (the cart
quote named the seller as carrier); `deliveryPriceNet` is still the delivery price the buyer pays, but it is the
**seller's** revenue, invoiced on the seller's goods invoice without commission — no platform `TRANSPORT` invoice and no
platform delivery revenue (analytics `platform_revenue_facts.delivery_price_net = 0`). Missing = `PLATFORM`.
