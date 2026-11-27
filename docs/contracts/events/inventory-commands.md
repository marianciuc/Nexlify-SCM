# Topic `inventory-commands` (writer: orders only; reader: inventory) + expected `inventory-events` replies

Conventions (envelope, key = orderId, money, idempotency): see `order-events.md` §0.
aggregateType = `Order`, aggregateId = orderId. Consumer group at inventory: `inventory`.

## Commands (orders → inventory)

| eventType | Natural idempotency key | payload | Reply |
|---|---|---|---|
| `ReserveStock` | `orderId` (a resend for the same order must return the existing reservation, not reserve twice) | `orderId*`, `orderNumber*`, `sellerCompanyId*`, `buyerCompanyId*`, `lines*[{offerId*, productId, sku, qty*: int}]`, `dropOff{lat, lon}` (nullable when the location has no geo), `expiresAt*: ts \| null` (= the order's `paymentDueAt`, soft reservation TTL; null when the order has no payment deadline), `preferredAllocation*[{warehouseId, offerId, qty}]` (always present, `[]` when orders has no preference; BL-57: the sourcing option chosen by orders at checkout — inventory reserves FEFO inside those warehouses when it is still fully satisfiable, else falls back to ADR-012) | `StockReserved` or `StockReservationFailed` |
| `ConfirmReservation` | `reservationId` | `orderId*`, `reservationId*` | none (soft → hard; must be no-op when already confirmed) |
| `ConsumeStock` | `shipmentId` | `orderId*`, `reservationId*`, `shipmentId*`, `warehouseId` (nullable if logistic did not report it), `buyerCompanyId*`, `pickedQty[{offerId, qty}]` (empty = whole allocation of that warehouse; orders currently always sends `[]`, partial picks are not reported) | `StockConsumed` |
| `ReleaseReservation` | `orderId` | `orderId*`, `reservationId` (**nullable**: orders may not know it yet, e.g. reservation timeout — release whatever is reserved for the orderId, no-op if none), `reason*` (`BUYER_CANCEL\|PAYMENT_TIMEOUT\|RESERVATION_TIMEOUT\|ORDER_CANCELLED\|LATE_RESERVATION`) | `StockReservationReleased` (optional when nothing was reserved) |

## Replies orders consumes from `inventory-events` (producer: inventory, key = orderId)

| eventType | payload (orders reads these fields) | orders reaction |
|---|---|---|
| `StockReserved` | `orderId*`, `reservationId*`, `expiresAt*: ts`, `allocations*[{warehouseId*, offerId*, productId, batchNumber, qty*, expiryDate}]` | SUBMITTED → RESERVED, stores reservationId + allocations, sends `IssueInvoices`. If order already cancelled → `ReleaseReservation` |
| `StockReservationFailed` | `orderId*`, `missing*[{offerId, sku, requested, available}]`, `reason` | SUBMITTED → CANCELLED_OUT_OF_STOCK |
| `StockReservationReleased` | `orderId*`, `reservationId`, `reason` | saga compensation bookkeeping only |
| `StockReservationExpired` | `orderId*`, `reservationId*` | if AWAITING_PAYMENT/PAYMENT_FAILED → CANCELLED{PAYMENT_TIMEOUT} without `ReleaseReservation` |
| `StockConsumed` | `orderId*`, `shipmentId*`, `movements[{batchNumber, qty}]`, `cogsNet: money` | logged (analytics owns cost facts) |

Allocations drive `CreateShipments.pickups[]` (grouped by `warehouseId`) — please always include `warehouseId` and `offerId`.

## Synchronous pricing call (orders → inventory, REST, used by checkout/quote)

orders prices every line on the server (note 08 I2 / note 35). It calls
`GET {INVENTORY_SERVICE_URL:http://localhost:8083}/api/v1/catalog/offers?ids=<offerId>,<offerId>` with a bearer JWT (ADR-005): the buyer's JWT inside the checkout request, else the `nexlify-internal`
client-credentials token (`SYSTEM_INTERNAL`), plus `X-Correlation-Id` (timeout 2 s).
Expected response: array of `catalog/offers-types.ts:ProductOffer` (`id, masterProductId, seller{id,name,city,nip,score}, status, tiers[{minQty, unitPrice}], priceSource, moq, step, stock, unit, deliveryFrom, weightKg`).
**Optional extra fields orders reads when present** (please add them, they are compatible): `productName`, `gtin`, `vatRate` (default 23),
`commissionRatePct` (default 3), `unitCostEstimate` (decimal string), `warehouseId` (suggested pickup warehouse),
`categoryId` (leaf category of the master product; copied to the order line and `OrderSubmitted.lines[].categoryId`).
When `productName` is absent orders calls `GET /api/v1/catalog/master-products/{masterProductId}` for `name`/`gtin`.
Unit price = tier with the highest `minQty ≤ qty`; MOQ/step violation → 422 `OFFER_QTY_RULE`; offer not ACTIVE → 422 `CATALOG_SKU_INACTIVE`.

## Sourcing options (orders → inventory, REST, BL-57, vault 39 §2.1 / ADR-033)

`POST {INVENTORY_SERVICE_URL}/api/v1/catalog/pricing/quote` (any authenticated caller; orders sends the buyer's JWT, read-only)
request `{lines*[{offerId*, qty*}], dropOff{lat, lon}}` → `{sellers[{sellerCompanyId, sourcingOptions[{rank, singleWarehouse, warehouses[{warehouseId, code, name, address, distanceKm}], allocation[{warehouseId, offerId, qty}]}], shortages[{offerId, requested, available}]}]}`.
Inventory enumerates subsets of the seller's active warehouses that cover all lines by `available` (same batch eligibility as the reservation), keeps minimal subsets, at most 3: single warehouse first, then fewer warehouses, then nearer to `dropOff`.
orders quotes each option at logistic (`POST /logistics/quotes`, one per warehouse with `pickupWarehouseId`), filters `ETA ≤ requiredBy`, picks `min Σ C_solo` (tie ±3 % → fewer warehouses), stores the choice with the delivery quote and sends it as `ReserveStock.preferredAllocation`. Inventory unavailable → no options, checkout continues with the plain quote (ADR-012).
The same sourcing runs for every order path: checkout (cart), T3 submit of an imported draft, ERP import
(`POST /orders/imports`) and RFQ awards without an agreed delivery price (`CheckoutSourcing.quoteSeller`); `requiredBy`
is only sent from the cart. `distanceKm` feeds the orders fallback tariff when logistic does not answer.
**ADR-012 fallback → re-quote (vault 39 §2.1 step 4):** when `StockReserved.allocations` differ from the
`preferredAllocation` that was sent (inventory fell back to ADR-012), orders re-quotes delivery for the actually
reserved warehouses (one logistic quote per warehouse) before `IssueInvoices`, updating the order's
`deliveryPriceNet`, VAT, `totalGross` and quote id; orders without a preference are never re-quoted.
