# Topic `inventory-commands` (writer: orders only; reader: inventory) + expected `inventory-events` replies

Conventions (envelope, key = orderId, money, idempotency): see `order-events.md` §0.
aggregateType = `Order`, aggregateId = orderId. Consumer group at inventory: `inventory`.

## Commands (orders → inventory)

| eventType | Natural idempotency key | payload | Reply |
|---|---|---|---|
| `ReserveStock` | `orderId` (a resend for the same order must return the existing reservation, not reserve twice) | `orderId*`, `orderNumber*`, `sellerCompanyId*`, `buyerCompanyId*`, `lines*[{offerId*, productId, sku, qty*: number}]`, `dropOff{lat, lon}` (nullable when the location has no geo), `expiresAt*: ts` (= payment deadline; soft reservation TTL), `preferredAllocation[{warehouseId, offerId, qty}]` (optional, may be empty) | `StockReserved` or `StockReservationFailed` |
| `ConfirmReservation` | `reservationId` | `orderId*`, `reservationId*` | none (soft → hard; must be no-op when already confirmed) |
| `ConsumeStock` | `shipmentId` | `orderId*`, `reservationId*`, `shipmentId*`, `warehouseId` (nullable if logistic did not report it), `buyerCompanyId*`, `pickedQty[{offerId, qty}]` (empty/absent = whole allocation of that warehouse) | `StockConsumed` |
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
`GET {INVENTORY_SERVICE_URL:http://localhost:8083}/api/v1/catalog/offers?ids=<offerId>,<offerId>` with the internal identity headers
`X-User-Id: 00000000-0000-0000-0000-000000000000`, `X-Tenant-Id: <buyer company id>`, `X-User-Roles: SYSTEM_INTERNAL`,
`X-Company-Capabilities: BUY`, `X-Correlation-Id`, and `X-Internal-Auth: $NEXLIFY_INTERNAL_SECRET` when set (timeout 2 s).
Expected response: array of `catalog/offers-types.ts:ProductOffer` (`id, masterProductId, seller{id,name,city,nip,score}, status, tiers[{minQty, unitPrice}], priceSource, moq, step, stock, unit, deliveryFrom, weightKg`).
**Optional extra fields orders reads when present** (please add them, they are compatible): `productName`, `gtin`, `vatRate` (default 23),
`commissionRatePct` (default 3), `unitCostEstimate` (decimal string), `warehouseId` (suggested pickup warehouse).
When `productName` is absent orders calls `GET /api/v1/catalog/master-products/{masterProductId}` for `name`/`gtin`.
Unit price = tier with the highest `minQty ≤ qty`; MOQ/step violation → 422 `OFFER_QTY_RULE`; offer not ACTIVE → 422 `CATALOG_SKU_INACTIVE`.
