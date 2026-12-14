# Topic `rfq-events` (owner: rfq)

Source: vault note 23 §6/§8, flow 43, note 06 §4 (edition 2). Envelope and conventions as in `order-events.md` §0
(envelope v1 via `OutboxWriter`, `money = {"amount": "1234.50", "currency": "PLN"}`, `vatRate` = number `23`,
`ts` = ISO instant, `date` = `YYYY-MM-DD`). **Key = `rfqId`**, `aggregateType = "Rfq"`, `aggregateId = rfqId`,
`tenantId = buyerCompanyId`. Consumers: orders (RfqAwarded), notification, analytics, integration.

## Events

| eventType | v | When | payload |
|---|---|---|---|
| `RfqPublished` | 1 | DRAFT → PUBLISHED | `rfqId*`, `rfqNumber*`, `buyerCompanyId*`, `title*`, `deadline*: ts`, `visibility*` (`CATEGORIES\|INVITED\|PUBLIC`), `public*: bool`, `targetPriceVisible*`, `invitedSellerIds*[uuid]`, `matchedSellerIds*[uuid]` (CATEGORIES only: sellers matched by category — same rule as the reach count — that are not invited; `[]` for INVITED / PUBLIC; notification invites them, additive 2026-11-27), `categories*[string]` (lower-case top-level labels), `lines*[{lineId*, type*` (`CATALOG\|FREE_TEXT`)`, masterProductId, category, name*, qty*, uom*, requiredBy: date, targetUnitPriceNet: money (only when visible)}]` |
| `BidSubmitted` | 1 | bid submitted / new revision | `rfqId*`, `rfqNumber*`, `buyerCompanyId*`, `bidId*`, `sellerCompanyId*`, `revision*`, `linesCovered*`, `goodsNet*: money`, `totalNet*: money` (= goods) |
| `BidWithdrawn` | 1 | seller withdraws before the deadline | `rfqId*`, `rfqNumber*`, `buyerCompanyId*`, `bidId*`, `sellerCompanyId*` |
| `CounterOfferSent` | 1 | CLOSED → NEGOTIATING | `rfqId*`, `rfqNumber*`, `buyerCompanyId*`, `counterId*`, `bidId*`, `sellerCompanyId*`, `expiresAt*: ts`, `lines*[{rfqLineId*, requestedUnitPriceNet*: money}]` |
| `CounterOfferAnswered` | 1 | seller answers / 48 h passes | `rfqId*`, `rfqNumber*`, `buyerCompanyId*`, `counterId*`, `bidId*`, `sellerCompanyId*`, `decision*` (`ACCEPTED\|REVISED\|REJECTED\|EXPIRED`), `newRevision` |
| `RfqAwarded` | **2** | award (one event **per award** = seller × delivery address) | see below |
| `RfqClosed` | 1 | deadline passed (PUBLISHED → CLOSED) | `rfqId*`, `rfqNumber*`, `buyerCompanyId*`, `reason*` (`DEADLINE`) |
| `RfqCancelled` | 1 | buyer cancels | `rfqId*`, `rfqNumber*`, `buyerCompanyId*`, `reason`, `message`, `notifiedSellerIds*[uuid]` |

## `RfqAwarded` v2 → orders creates one order (flow 43, F-02)

```json
{
  "eventType": "RfqAwarded", "eventVersion": 2, "aggregateType": "Rfq", "aggregateId": "<rfqId>",
  "tenantId": "<buyerCompanyId>",
  "payload": {
    "rfqId": "uuid", "rfqNumber": "ZO/2026/11/0018", "awardId": "uuid", "bidId": "uuid",
    "buyerCompanyId": "uuid", "sellerCompanyId": "uuid", "awardedBy": "uuid (user)", "awardedAt": "ts",
    "mode": "Total|PerItem (free string)",
    "notAwardedSellerIds": ["uuid"],
    "deliveryLocationId": "20000000-0000-0000-0000-000000000011", "requiredBy": "2026-12-12",
    "deliveryWindow": {"from": "ts", "to": "ts"},
    "deliveryQuoteId": null,
    "deliveryPriceNet": {"amount": "297.15", "currency": "PLN"},
    "goodsNet": {"amount": "9896.00", "currency": "PLN"},
    "totalNet": {"amount": "9896.00", "currency": "PLN"},
    "lines": [{
      "rfqLineId": "0018-1", "offerId": "uuid", "masterProductId": "uuid", "productId": "uuid (= masterProductId)",
      "sku": "FS-23-500", "gtin": "5901234000031", "name": "Folia stretch 23 µm…", "unit": "szt.", "qty": 400,
      "unitPriceNet": {"amount": "17.00", "currency": "PLN"}, "vatRate": 23,
      "lineNet": {"amount": "6800.00", "currency": "PLN"},
      "targetUnitPriceNet": {"amount": "17.50", "currency": "PLN"} ,
      "priceSource": "RFQ"
    }]
  }
}
```

Field notes:
- `notAwardedSellerIds*[uuid]` (additive 2026-11-27): sellers who bid (submitted, not withdrawn) but won no line in this
  award decision. Filled on the **last** `RfqAwarded` of the decision only (`[]` on the others), so every loser is told
  once; a re-award of failed lines does not repeat sellers that had already lost. Notification sends `rfq-result.lost`.
- `deliveryLocationId` = id of the buyer's users location (`GET /companies/me/locations`, default = `kind DEFAULT`),
  resolved when the draft is created (re-resolved at award for old drafts carrying the `loc-main` placeholder); a buyer
  without any location gets 422 `RFQ_DELIVERY_LOCATION_MISSING` instead of an event.
- `lines[].sku` = the seller's offer SKU; `lines[].gtin` = GTIN of the delivered master product (mapped product for a
  free-text line, the substitute's product for a substitute), `null` when unknown. orders stores `gtin` (falls back to
  the catalog GTIN of the offer's master product, else empty) and never copies the SKU into the GTIN.

Rules for the orders consumer:
- **Idempotency by `awardId`** (`orders.rfq_award_id UNIQUE`): a replayed event never creates a second order.
- Order lines are identified by `offerId` (always the seller's offer; for a substitute it is the substitute offer,
  for a free-text line the offer the seller proposed, mapped by the buyer to `masterProductId`).
- Price = `unitPriceNet` from the bid (`price_source = RFQ`), not the catalog; commission by category as usual.
- `deliveryPriceNet` is the delivery agreed at the award (bid quote or the buyer-accepted re-quote); orders may
  re-quote and keep the goods price unchanged. `deliveryQuoteId` is null (logistics quote API not agreed yet).
- `source = RFQ`; `RiskPolicy` applies as for checkout.

## What rfq expects back on `order-events` (request to the orders lane)

| eventType | fields rfq reads | effect in rfq |
|---|---|---|
| `OrderSubmitted` | **`rfqAwardId`** (required for RFQ orders), `orderId`, `orderNumber`, `riskTier` | award → `ORDER_CREATED`, order number shown to buyer and seller |
| `OrderStatusChanged` | `orderId`, `to`, `at`, `reason` | award order status / history (SCR-121 polling) |
| `OrderCancelled` | `orderId` (and `rfqAwardId` if present), `reason` | `OUT_OF_STOCK`, `RESERVATION_TIMEOUT`, `SELLER`, `COMPANY_BLOCKED` → award `FAILED`, lines open for re-award |

Please add `rfqAwardId` (nullable, set for `source = RFQ`) to `OrderSubmitted` and `OrderCancelled` in
`order-events.md`. Consumer group of rfq: `rfq`.
