# Topic `inventory-events` (writer: inventory only)

Envelope v1 and conventions as in `order-events.md` §0 (platform-commons `OutboxWriter`: `eventId, eventType, eventVersion,
occurredAt, producer="inventory-service", aggregateType, aggregateId, correlationId, causationId, tenantId, payload`).
Kafka key = `aggregateId`. All events are written to the outbox in the same transaction as the state change.
`money` fields are decimal strings (`"123.40"`) unless marked `money` = `{amount, currency}`. Ids are UUID strings.
Consumers must dispatch on `eventType` and ignore unknown types/fields (fields are only ever added).

Also consumed by inventory (for reference): `inventory-commands` (see `inventory-commands.md`, group `inventory`),
`order-events` (`OrderSubmitted`, `OrderCancelled`, `OrderStatusChanged` → picking queue metadata, group `inventory-fulfilment`),
`logistics-events` (`ShipmentPlanned`/`ShipmentPickedUp` with `kind=TRANSFER`; WS-6: `ShipmentPlanned`, `ShipmentPickedUp`, `ShipmentDelivered`, `ShipmentDeliveryFailed`, `ShipmentCancelled`, `ShipmentUnplanned` with `kind=DIRECT`; `DockSlotsAssigned`, `DockSlotChanged`),
`user-events` (`CompanyRegistered`, `CompanyVerified`, `CompanyBlocked`, `CompanyUnblocked` → seller/buyer directory, group `inventory-directory`;
optional `name`, `city` are used when present).

**Meaning of `offerId` in stock events (WS-1).** `offerId` (and `productId` where both are sent) means "product id; equals the
offer id when the product is published". A company can keep products in its warehouse that have no marketplace offer, so the
stock events (`StockReceived`, `StockConsumed`, `StockLevelLow`, `CostAdjusted`, `StockAdjusted`, `StockTransferDispatched`,
`RebalanceProposed`) can carry an id that no consumer has seen through `OfferUpserted`. A consumer must not look the offer
up and must not fail on an unknown id: skip or store the id as is (an exception ends in `inventory-events.DLT`). The field
is not renamed. New events and APIs say `productId`.

## 1. Saga replies (aggregateType `Order`, aggregateId = orderId, tenantId = seller)

| eventType | payload |
|---|---|
| `StockReserved` | `orderId*`, `reservationId*`, `sellerCompanyId*`, `expiresAt*: ts`, `allocations*[{warehouseId*, offerId*, productId (= masterProductId), batchNumber, qty*, expiryDate (YYYY-MM-DD\|null)}]`. Re-published unchanged for a resent `ReserveStock` of the same order. |
| `StockReservationFailed` | `orderId*`, `sellerCompanyId*`, `missing*[{offerId, productId (= offerId), sku, requested, available}]`, `reason* (INSUFFICIENT_STOCK\|OFFER_UNAVAILABLE\|NO_LINES)`. Nothing is reserved (all-or-nothing). |
| `StockReservationReleased` | `orderId*`, `reservationId*`, `reason` (from the command; `EXPIRED` never appears here). |
| `StockReservationExpired` | `orderId*`, `reservationId*` (soft reservation passed `expiresAt`; stock returned). |
| `StockConsumed` | `orderId*`, `shipmentId*`, `reservationId*`, `wzNumber*`, `consumedAfterRelease*: bool`, `movements*[{batchNumber, qty, warehouseId, offerId, unitCostNet}]` (`unitCostNet`: batch landed unit cost, decimal string ≥ 2 dp, additive 2026-11-26), `cogsNet*: money`. One per (shipment, reservation); idempotent per `shipmentId`. |

## 2. Stock (aggregateType `Offer` / `StockDocument` / `Warehouse`)

| eventType | key | payload |
|---|---|---|
| `StockLevelLow` | offerId | aggregateType `Offer` (until 2026-11-27 the saga's `Order` was written by mistake). `productId*` (= offerId), `offerId*`, `sku*` (nullable), `warehouseId*`, `available*`, `reorderPoint*`, `maxLevel` (optional, present when the stock level has a maximum; additive), `reorderQty` (optional, present when set; additive), `sellerCompanyId*`, `notify[]` (`WSV\|SAL\|OWN`). Once per crossing below the reorder point (re-armed when stock recovers). Written by `LowStockMonitor.check` after every path that changes availability: saga reserve and consume, WZ/RW/MM, a negative INW, batch block/unblock, recall, storno, transfer creation and cancel, a reservation moved off a recalled batch, a changed minimum, and receipts. |
| `StockReceived` | offerId | `warehouseId*`, `productId*` (= offerId, vault 06 name), `offerId*` (vault 34 §10; added 2026-11-27), `batchNumber*`, `qty*`, `expiryDate`, `documentId*`, `unitCostNet*` (decimal string). Per PZ line. No `masterProductId`: resolve it from the offer. |
| `GoodsReceiptPosted` | documentId | `documentId*`, `number*`, `warehouseId*`, `ownerCompanyId*`, `postedAt*`, `lines*[]`, `totalValueNet*`. |
| `StockAdjusted` | documentId | `documentId*`, `number*`, `type* (PW\|RW\|WZ\|MM\|INW)`, `warehouseId*`, `targetWarehouseId` (MM), `reason`, `reversal` (storno), `lines*[]`, `valueNet`. |
| `DirectSaleIssued` | documentId | aggregateType `StockDocument`, version 1. Direct sales (WS-2), written by `SalesDocumentListener` through `TradeEvents` when a WZ linked to a sales order is posted, and again when it is cancelled (storno). `salesOrderId*`, `salesOrderNumber*` (`ZS/…`), `counterpartyId*`, `companyId*` (the seller, the tenant of the event), `counterpartyName`: string (optional, the order's `cp_name`), `warehouseId*`, `documentId*`, `documentNumber*` (WZ), `reversal*: bool`, `postedAt*: ts`, `lines*[{productId*, quantity*: int (base units), revenueNet*: dec, costNet*: dec\|null}]`. `revenueNet` is the share of the order line net booked by this WZ (the shares of one order line sum to its `line_net`); `costNet` is batch unit cost × quantity at the moment of posting (a later PZK does not change it) and is null when the cost is unknown. **Reversal convention:** a cancelled WZ is announced by a second event of the same document with `reversal = true`, `quantity`, `revenueNet` and `costNet` negated, and `postedAt` = the time of the cancellation (not of the original posting); a consumer adds the two. No `orderId` and no `sellerCompanyId` on purpose: this is not a marketplace order. The optional keys (added in WS-5, version stays 1) carry the same values on a reversal as on the original event. Consumers: analytics (WS-5, group `analytics-demand`); other services ignore it. |
| `DirectPurchaseReceived` | documentId | aggregateType `StockDocument`, version 1. Direct purchases (WS-2), written by `PurchaseDocumentListener` through `TradeEvents` when a PZ linked to a purchase order is posted, and again when it is cancelled. `purchaseOrderId*`, `purchaseOrderNumber*` (`ZZ/…`), `counterpartyId*` (the supplier), `companyId*` (the buyer, the tenant), `counterpartyName`: string (optional, the order's `cp_name`), `purchaseOrderDate`: date (optional, `yyyy-MM-dd`), `purchaseOrderSentAt`: ts\|null (optional), `expectedDate`: date\|null (optional), `warehouseId*`, `documentId*`, `documentNumber*` (PZ), `reversal*: bool`, `postedAt*: ts`, `lines*[{productId*, quantity*: int (base units), amountNet*: dec}]`. `amountNet` is the booked goods value of the PZ line (landed costs such as transport are excluded). Reversal convention as for `DirectSaleIssued`: `reversal = true`, `quantity` and `amountNet` negated, `postedAt` = the time of the cancellation. No `orderId` and no `sellerCompanyId`. The optional keys (added in WS-5, version stays 1) carry the same values on a reversal as on the original event. Consumers: analytics (WS-5, group `analytics-demand`); other services ignore it. |
| `CostAdjusted` | documentId | `documentId*`, `number*` (PZK), `refDocNo*` (PZ), `offerId*`, `batchNumber*`, `deltaUnitCostNet*`, `consumedQty*`, `cogsAdjustmentNet*`, `orderShares[]` (COGS share of already-issued units per order). |
| `BatchRecalled` (BL-50) | offerId | aggregateType `Offer`. `stockItemId*` (= `batchId*`, vault 34 §10 name), `batchNumber*`, `offerId*`, `sellerCompanyId*`, `warehouseId*`, `reason*`, `recalledAt*`, `recalledBatchIds*[]` (the batch + the batches its stock moved into by MM), `affectedOrders*[]` (order ids: WZ-issued or still reserved), `affectedOrderNumbers*[]`, `affectedBuyerCompanyIds*[]`. Written by `BatchRecallService.recall` (`POST /inventory/batches/{id}/recall`). No costs. Once per batch (RECALLED is terminal). |
| `WarehouseUpserted` | warehouseId | `warehouseId*`, `ownerCompanyId*`, `code*`, `lat`, `lon` (null until a pin is set), `address*`, `pickupWindows*[]`, `serviceTimeMin*`, `dockCount*`, `active*`. |
| `StockTransferDispatched` | transferId | `transferId*`, `number*` (MM), `ownerCompanyId*`, `offerId*`, `fromWarehouseId*`, `toWarehouseId*`, `qty*`, `documentNo*`, `batches*[{batchId, batchNumber, qty}]`, `dispatchedAt*`. |
| `StockTransferReceived` | transferId | as dispatched + `receivedQty*`, `shortage*`, `receivedAt*`. |
| `RebalanceProposed` | proposalId | `proposalId*`, `ownerCompanyId*`, `offerId*`, `fromWarehouseId*`, `toWarehouseId*`, `qty*`, `benefitNet*`, `transferPriceNet*`, `validUntil*`. |

## 3. Fulfilment (aggregateType `FulfilmentOrder`, aggregateId = orderId, key = orderId) — new, not in vault note 06

The aggregate type is the picking order (`FulfilmentService.AGGREGATE`), the id is the order's: per-order ordering
with the saga replies is kept. Consumers dispatch on `eventType`, never on `aggregateType`.

| eventType | payload | consumer reaction |
|---|---|---|
| `FulfilmentStarted` | `orderId*`, `orderNumber*`, `sellerCompanyId*`, `warehouseId*`, `startedAt*: ts` | orders: PAID → IN_PROCESSING (first pick confirmed). |
| `ShipmentReady` | `orderId*`, `orderNumber*`, `sellerCompanyId*`, `buyerCompanyId`, `warehouseId*`, `units*[{sscc, type (EUR_PALLET\|BOX), weightKg}]`, `handlingUnits*` (count), `weightKg*`, `deliveryWindow{from, to}`, `readyAt*: ts` | logistics: shipment READY_FOR_PLANNING (planner pool); orders informational. |

## 4. Catalog and pricing

| eventType | key | payload |
|---|---|---|
| `MasterProductUpserted` | masterProductId | `masterProductId*`, `gtin`, `name*`, `categoryId*` (leaf), `categoryName*` (leaf name), `categoryPath*[]` (names top → leaf), `topCategoryId*`, `brand`, `status* (PROVISIONAL\|ACTIVE\|MERGED\|REJECTED\|DISCONTINUED)`, `attributes{}`, `volumeL`, `mergedIntoId`. rfq matches sellers to tenders by `categoryId`/`topCategoryId`. |
| `MasterProductMerged` | masterProductId (from) | `fromId*`, `toId*`, `offerMoves*[{offerId, sellerCompanyId*, fromOfferArchived, targetOfferId}]` (`sellerCompanyId` = owner of the moved offer, additive 2026-11-27; notification `catalog-merged`). |
| `ProductProposed` | proposalId | `proposalId*`, `proposerCompanyId*`, `status*`, `name*`, `gtin*`, `brand`, `categoryId`, `matchScore*`, `masterProductId`, `offerId`, `submittedAt*`. |
| `ProductProposalDecided` | proposalId | `proposalId*`, `proposerCompanyId*`, `decision* (AUTO_LINKED\|PROVISIONAL_CREATED\|APPROVED\|LINKED\|REJECTED)`, `masterProductId`, `offerId`, `reason`, `comment`. |
| `OfferUpserted` | offerId | Always: `offerId*`, `masterProductId*`, `sellerCompanyId*`, `status* (DRAFT\|ACTIVE\|PAUSED\|ARCHIVED)`, `moq` (int ≥ 1, the offer MOQ; in every shape since 2026-11-28, additive — rfq projects it for I11 "award not less than the offer MOQ"; a consumer treats an absent `moq` as unknown), `orderMultiple` (int ≥ 1, the order multiple; in every shape since 2026-11-28, additive — rfq projects it for I5 "a bid quantity respects the offer multiple and MOQ"; absent = unknown). The rest depends on the producer (4 shapes): price change and MOQ / multiple change (`PricingSupport`, also `PUT /seller/offers/{id}/packaging`) `netPrice`, `tiers[{minQty, unitPrice}]`; seller edit (`SellerOfferService`) `netPrice`, `actor`; ERP import (`ImportService`) `netPrice`, `source = IMPORT`; moderation (`ModerationEvents`) `listPriceNet`, `sellerSku`, `vatRate` (number `23`; a string `"23"` until 2026-11-27), `leadTimeDays` and no `netPrice`. `netPrice`/`listPriceNet` are decimal strings. Consumers read the fields they need when present. |
| `ProductUpserted` | productId | aggregateType `Product`, tenantId = the owning company. `productId*`, `companyId*`, `sku*`, `name*`, `gtin` (nullable), `baseUnit*`, `vatRate*` (`23\|8\|5\|0\|ZW`), `groupName` (nullable), `brand` (nullable), `status*`, `published*: bool` (the product has a marketplace offer that is not ARCHIVED). Written by `ProductService` on every create, update, archive and publication change of a company product (warehouse card, with or without a marketplace offer). A product that is not published has no `OfferUpserted`: a consumer must not expect one before it sees stock events of that id. |
| `OfferMarginOverridden` | offerId | `offerId*`, `sellerCompanyId*`, `netPrice*`, `marginPct*`, `reason* (CLEARANCE\|EXPIRING_BATCH\|STRATEGIC)`, `validUntil*`, `approvedBy*` (audit of a price below the 5 % margin floor). |
| `ProductLogisticsProfileChanged` | offerId | `productId*` (= offerId), `offerId*`, `masterProductId*`, `sellerCompanyId*`, `moq*`, `multiple*`, `packaging*[{level (CARTON\|PALLET; UNIT is never sent), unitsPerLevel, palletType, lengthMm, widthMm, heightMm, grossWeightKg, stackable, maxStackLayers, thisSideUp, fragile}]` (always one CARTON and one PALLET level). |
| `PriceContractSaved` / `PriceContractEnded` | contractId | `contractId*`, `number*`, `sellerCompanyId*`, `buyerCompanyId` (nullable), `validFrom*: date`, `validTo*: date`, `ended*: bool` (`true` in `PriceContractEnded`), `lines*[{offerId*, netPrice*: decimal string, minQty*}]`. No buyer name and no `created` flag: read the buyer from the users directory. |

## 5. Delivery of direct sales by the company's own fleet (WS-6 §5.11; aggregateType `SalesOrder`, key = `salesOrderId`, tenantId = the seller company)

Written to the outbox by `SalesOrderService` (confirm, cancel, delivery change) and `SalesDocumentListener` (the order became `ISSUED`) through `TradeEvents`. Only for orders with `delivery.mode = OWN_FLEET`; the company needs the `TRANSPORT` module to choose it, but an order keeps its delivery when the module is switched off later. Version 1; the keys marked `*` are always present. `DirectSaleIssued` is unchanged and still ignored by `logistic`. Consumer: `logistic` (Task 10 of WS-6, creates and releases the `kind = DIRECT` shipment); other services ignore these events.

| eventType | when | payload |
|---|---|---|
| `DirectDeliveryRequested` | the order with `OWN_FLEET` is confirmed (or switched from PICKUP to OWN_FLEET after confirming) → `delivery.status = REQUESTED` | `salesOrderId*`, `number*` (`ZS/…`), `companyId*` (the carrier and the seller), `warehouseId*` (pickup point), `receiverName` (the order's `cp_name`), `street*`, `postalCode*`, `city*`, `lat*: number`, `lng*: number`, `date`: date\|null (requested delivery day), `windowFrom*`, `windowTo*` (`HH:mm`, default `08:00`–`16:00`, warehouse local time), `note`: string\|null, `lines*[{productId*, quantity*: int (base units)}]`. |
| `DirectDeliveryReady` | the order became `ISSUED` (every line issued; a partial WZ sends nothing) → `READY` | `salesOrderId*`, `number*`, `companyId*`, `warehouseId*`. |
| `DirectDeliveryCancelled` | the order was cancelled, or switched to PICKUP, while the delivery is `REQUESTED`, `READY` or `PLANNED` → `CANCELLED` | `salesOrderId*`, `number*`, `companyId*`, `reason`: `ORDER_CANCELLED`\|`MODE_CHANGED`. With the delivery `IN_TRANSIT` or `DELIVERED` cancel and switch are refused (409 `SALES_ORDER_DELIVERY_LOCKED`). |

**Status back** (inventory consumes `logistics-events`, group `inventory-transfers`, only `kind = DIRECT`, matched by `salesOrderId`, and when present `carrierCompanyId` must be the order's company): `ShipmentPlanned` → `PLANNED` (+ `shipmentNumber`), `ShipmentPickedUp` → `IN_TRANSIT`, `ShipmentDelivered` → `DELIVERED` (+ `deliveredAt`), `ShipmentDeliveryFailed` → `FAILED`, `ShipmentCancelled` → `CANCELLED` (ignored when its `reason` is `MODE_CHANGED`/`ORDER_CANCELLED`: inventory withdrew the delivery itself and already applied it, and a late answer must not cancel a delivery asked for again), `ShipmentUnplanned` (trip cancelled) → `READY`, only from `PLANNED`. Only forward: `PLANNED` applies from `REQUESTED`/`READY`; `IN_TRANSIT` from those and `PLANNED`; `FAILED` from `PLANNED`/`IN_TRANSIT`; `DELIVERED` from any live status; `CANCELLED` from `REQUESTED`/`READY`/`PLANNED`. `DELIVERED` and `CANCELLED` are final; a late or replayed event changes nothing.
