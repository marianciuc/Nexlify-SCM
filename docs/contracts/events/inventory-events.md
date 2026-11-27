# Topic `inventory-events` (writer: inventory only)

Envelope v1 and conventions as in `order-events.md` §0 (platform-commons `OutboxWriter`: `eventId, eventType, eventVersion,
occurredAt, producer="inventory-service", aggregateType, aggregateId, correlationId, causationId, tenantId, payload`).
Kafka key = `aggregateId`. All events are written to the outbox in the same transaction as the state change.
`money` fields are decimal strings (`"123.40"`) unless marked `money` = `{amount, currency}`. Ids are UUID strings.
Consumers must dispatch on `eventType` and ignore unknown types/fields (fields are only ever added).

Also consumed by inventory (for reference): `inventory-commands` (see `inventory-commands.md`, group `inventory`),
`order-events` (`OrderSubmitted`, `OrderCancelled`, `OrderStatusChanged` → picking queue metadata, group `inventory-fulfilment`),
`logistics-events` (`ShipmentPlanned`/`ShipmentPickedUp` with `kind=TRANSFER`, `DockSlotsAssigned`, `DockSlotChanged`),
`user-events` (`CompanyRegistered`, `CompanyVerified`, `CompanyBlocked`, `CompanyUnblocked` → seller/buyer directory, group `inventory-directory`;
optional `name`, `city` are used when present).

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
| `StockLevelLow` | offerId | `productId*` (= offerId), `offerId*`, `sku*`, `warehouseId*`, `available*`, `reorderPoint*`, `sellerCompanyId*`, `notify[]` (`WSV\|SAL\|OWN`). Once per crossing below the reorder point (re-armed when stock recovers). |
| `StockReceived` | offerId | `warehouseId*`, `productId*` (= offerId), `offerId*`, `masterProductId`, `batchNumber*`, `qty*`, `expiryDate`, `documentId*`, `unitCostNet*`. Per PZ/PW line. |
| `GoodsReceiptPosted` | documentId | `documentId*`, `number*`, `warehouseId*`, `ownerCompanyId*`, `postedAt*`, `lines*[]`, `totalValueNet*`. |
| `StockAdjusted` | documentId | `documentId*`, `number*`, `type* (PW\|RW\|WZ\|MM\|INW)`, `warehouseId*`, `targetWarehouseId` (MM), `reason`, `reversal` (storno), `lines*[]`, `valueNet`. |
| `CostAdjusted` | documentId | `documentId*`, `number*` (PZK), `refDocNo*` (PZ), `offerId*`, `batchNumber*`, `deltaUnitCostNet*`, `consumedQty*`, `cogsAdjustmentNet*`, `orderShares[]` (COGS share of already-issued units per order). |
| `WarehouseUpserted` | warehouseId | `warehouseId*`, `ownerCompanyId*`, `code*`, `lat`, `lon` (null until a pin is set), `address*`, `pickupWindows*[]`, `serviceTimeMin*`, `dockCount*`, `active*`. |
| `StockTransferDispatched` | transferId | `transferId*`, `number*` (MM), `ownerCompanyId*`, `offerId*`, `fromWarehouseId*`, `toWarehouseId*`, `qty*`, `documentNo*`, `batches*[{batchId, batchNumber, qty}]`, `dispatchedAt*`. |
| `StockTransferReceived` | transferId | as dispatched + `receivedQty*`, `shortage*`, `receivedAt*`. |
| `RebalanceProposed` | proposalId | `proposalId*`, `ownerCompanyId*`, `offerId*`, `fromWarehouseId*`, `toWarehouseId*`, `qty*`, `benefitNet*`, `transferPriceNet*`, `validUntil*`. |

## 3. Fulfilment (aggregateType `Order`, aggregateId = orderId) — new, not in vault note 06

| eventType | payload | consumer reaction |
|---|---|---|
| `FulfilmentStarted` | `orderId*`, `orderNumber*`, `sellerCompanyId*`, `warehouseId*`, `startedAt*: ts` | orders: PAID → IN_PROCESSING (first pick confirmed). |
| `ShipmentReady` | `orderId*`, `orderNumber*`, `sellerCompanyId*`, `buyerCompanyId`, `warehouseId*`, `units*[{sscc, type (EUR_PALLET\|BOX), weightKg}]`, `handlingUnits*` (count), `weightKg*`, `deliveryWindow{from, to}`, `readyAt*: ts` | logistics: shipment READY_FOR_PLANNING (planner pool); orders informational. |

## 4. Catalog and pricing

| eventType | key | payload |
|---|---|---|
| `MasterProductUpserted` | masterProductId | `masterProductId*`, `gtin`, `name*`, `categoryId*` (leaf), `categoryName*` (leaf name), `categoryPath*[]` (names top → leaf), `topCategoryId*`, `brand`, `status* (PROVISIONAL\|ACTIVE\|MERGED\|REJECTED\|DISCONTINUED)`, `attributes{}`, `volumeL`, `mergedIntoId`. rfq matches sellers to tenders by `categoryId`/`topCategoryId`. |
| `MasterProductMerged` | masterProductId (from) | `fromId*`, `toId*`, `offerMoves*[{offerId, fromOfferArchived, targetOfferId}]`. |
| `ProductProposed` | proposalId | `proposalId*`, `proposerCompanyId*`, `status*`, `name*`, `gtin*`, `brand`, `categoryId`, `matchScore*`, `masterProductId`, `offerId`, `submittedAt*`. |
| `ProductProposalDecided` | proposalId | `proposalId*`, `proposerCompanyId*`, `decision* (AUTO_LINKED\|PROVISIONAL_CREATED\|APPROVED\|LINKED\|REJECTED)`, `masterProductId`, `offerId`, `reason`, `comment`. |
| `OfferUpserted` | offerId | `offerId*`, `masterProductId*`, `sellerCompanyId*`, `status* (DRAFT\|ACTIVE\|PAUSED\|ARCHIVED)`, `netPrice*`, `tiers[{minQty, unitPrice}]` (price changes), `source` (`IMPORT` for ERP imports), `actor`. |
| `OfferMarginOverridden` | offerId | `offerId*`, `sellerCompanyId*`, `netPrice*`, `marginPct*`, `reason* (CLEARANCE\|EXPIRING_BATCH\|STRATEGIC)`, `validUntil*`, `approvedBy*` (audit of a price below the 5 % margin floor). |
| `ProductLogisticsProfileChanged` | offerId | `productId*` (= offerId), `sellerCompanyId*`, `packaging*[{level (UNIT\|CARTON\|PALLET), unitsPerLevel, palletType, lengthMm, widthMm, heightMm, grossWeightKg, stackable, maxStackLayers, thisSideUp, fragile}]`. |
| `PriceContractSaved` / `PriceContractEnded` | contractId | `contractId*`, `number*`, `sellerCompanyId*`, `buyerCompanyId`, `buyer*`, `created` (Saved), `lines[{offerId, netPrice, minQty}]`, `validFrom`, `validTo`. |
