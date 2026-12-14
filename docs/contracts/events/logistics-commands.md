# Topic `logistics-commands` (writer: orders only; reader: logistic) + expected `logistics-events` replies

Conventions (envelope, key = orderId, money, idempotency): see `order-events.md` §0.
aggregateType = `Order`, aggregateId = orderId. Consumer group at logistic: `logistic`.

## Commands (orders → logistic)

| eventType | Natural idempotency key | payload | Reply |
|---|---|---|---|
| `CreateShipments` | `orderId + warehouseId` | `orderId*`, `orderNumber*`, `sellerCompanyId*`, `buyerCompanyId*`, `buyerName`, `sellerName`, `pickups*[{warehouseId*, lines*[{offerId*, productId, sku, name, qty*: decimal string}]}]` (`qty` is a **decimal string**, e.g. `"40"`, unlike the integer `qty` of `ReserveStock`/`IssueInvoices`) (one entry per warehouse of the reservation allocations → one shipment each), `dropOff*{locationId*, lat, lon, address}` (`lat`/`lon` = users location `geo` captured at checkout, null when unknown, e.g. RFQ awards), `window*{from: ts, to: ts}`, `quoteId` (nullable for RFQ/import orders), `deliveryMode` (`PLATFORM`\|`SELLER`, optional, additive: only a cross-check - the carrier is the `delivery_quotes.carrier_company_id` of `quoteId`, no quote means the platform fleet; on a mismatch the quote wins and logistic logs a warning), `deliveryPriceNet*: money` | `ShipmentsCreated` |
| `CancelShipments` | `orderId` | `orderId*`, `reason*` | `ShipmentCancelled` per removed shipment (none for already picked-up) |

## Replies orders consumes from `logistics-events` (producer: logistic, key = orderId)

Events with `kind = "TRANSFER"` or `"DIRECT"` are ignored by orders (only `ORDER` moves the saga; also in `billing`, `notification`,
`integration`, `analytics` — only `inventory` reads `DIRECT`). `kind` absent = `ORDER`.

| eventType | payload (orders reads these fields) | orders reaction |
|---|---|---|
| `ShipmentsCreated` | `orderId*`, `shipments*[{shipmentId*, shipmentNumber, warehouseId*}]` | stores shipment projection (status CREATED), pendingShipments = N |
| `ShipmentPlanned` | `orderId*`, `shipmentId*`, `tripId*`, `tripNumber*`, `planningRunId*` (numeric id as a string), `deliveryDate*: date`, `pickupEta`, `deliveryEta`, `allocatedCostNet: money`, `soloCostNet: money` (vault 06 §4; no driver name — the driver is a trip detail) | projection only (status unchanged) |
| `ShipmentPickedUp` | `orderId*`, `shipmentId*`, `tripId`, `tripNumber`, `pickedUpAt*`, `warehouseId` | shipment PICKED_UP; sends `ConsumeStock`; when all picked up: IN_PROCESSING → SHIPPED |
| `ShipmentDelivered` | `orderId*`, `shipmentId*`, `deliveredAt*`, `podId`, `inFull*: bool`, `shortages*[{sscc, offerId, qty, kind}]` (per missing/damaged handling unit; **`offerId` is currently always `null`** — logistic defect, the spec wants the order line's offer), `withinWindow*: bool`, `receivedBy` | shipment DELIVERED; when all delivered: SHIPPED → DELIVERED (any `inFull=false` → DISPUTED with system dispute) |
| `ShipmentDeliveryFailed` | `orderId*`, `shipmentId*`, `stage*` (`PICKUP\|DELIVERY`; a cancellation is reported as `ShipmentCancelled`, not as `stage = CANCELLED` of vault 06 §3), `reason*`, `attempt*`, `willRetry*: bool` | `willRetry=false` and stage DELIVERY while SHIPPED → DISPUTED (UNDELIVERABLE); else logged |
| `ShipmentCancelled` | `orderId*`, `shipmentId*`, `previousStatus` | shipment CANCELLED (compensation bookkeeping) |
| `ShipmentUnplanned` | `kind = DIRECT` only (`salesOrderId*`, `shipmentId*`, `previousStatus = PLANNED`, `removedFromTripId`, `reason = TRIP_CANCELLED`): a cancelled trip put a direct sale's shipment back to the pool | ignored by orders (inventory: sales order delivery `PLANNED` → `READY`) |

Every shipment event also carries `orderNumber`, `shipmentNumber*`, `kind*` (`ORDER\|TRANSFER\|DIRECT`), `transferId`
(TRANSFER only), `warehouseId`, `buyerCompanyId`, `sellerCompanyId` (common shipment base).

### Carrier on `logistics-events` (WS-6 partner fleet, additive, version stays 1)

- Envelope `tenantId` = the **carrier** of the shipment, trip or run (platform id for the platform fleet, the partner
  company for a partner fleet). It is no longer a recipient: consumers address the parties named in the payload
  (`buyerCompanyId`, `sellerCompanyId`, `sellerCompanyIds[]`, `buyerCompanyIds[]`).
- Payload of all shipment events, `ShipmentsCreated`, `PlanningRunCompleted`, `TripCompleted`, `TransportDocumentIssued`:
  `carrierCompanyId`: uuid, `carrierKind`: `PLATFORM\|PARTNER` (`PLATFORM` when `carrierCompanyId` is the platform carrier).
  Absent in events written before WS-6 = platform.
- Shipment events: `kind` gains `DIRECT` (a partner's own sale delivered by its fleet) with `salesOrderId`,
  `salesOrderNumber` (only for `DIRECT`); `orderId` is null for them. `DockSlotsAssigned` / `DockSlotChanged` stay platform events.
- Consumers: `orders` only `ORDER`; `billing` only `TRANSFER`; `notification` and `integration` skip `DIRECT`, send to payload
  parties (carrier staff of the platform company only when `carrierKind = PLATFORM`; a partner that is also the seller is
  notified once as the seller); `analytics` skips `DIRECT` and stores `planning_run_facts.carrier_company_id` (absent = platform;
  the savings report and platform logistics KPIs count the platform carrier only).

## Other events on `logistics-events` (not consumed by orders)

Consumers: notification, analytics, inventory (dock slots, transfers). Fields from the producers (same as
`schemas/logistics-events.schema.json`).

| eventType | v | aggregateType | producer (class) | payload (`*` = always present) |
|---|---|---|---|---|
| `SealMismatchDetected` | 1 | `Order`/`Shipment` | DriverService.sealCheck | `orderId`: uuid \| null, `orderNumber`: string \| null, `shipmentId*`: uuid, `shipmentNumber*`: string, `kind*`: `ORDER\|TRANSFER`, `transferId`: uuid, `warehouseId`: uuid \| null, `buyerCompanyId`: uuid \| null, `sellerCompanyId`: uuid \| null, `tripId*`: uuid, `tripNumber*`: string, `expectedSeal`: string \| null, `foundSeal*`: string, `comment*`: string, `photos*`: int |
| `DeliveryRiskChanged` | 1 | `Order`/`Shipment` | OperationsService (risk job / at-risk action) | `orderId`: uuid \| null, `orderNumber`: string \| null, `shipmentId*`: uuid, `shipmentNumber*`: string, `kind*`: `ORDER\|TRANSFER`, `transferId`: uuid, `warehouseId`: uuid \| null, `buyerCompanyId`: uuid \| null, `sellerCompanyId`: uuid \| null, `previousRisk`: `LOW\|MEDIUM\|HIGH`, `risk*`: `LOW\|MEDIUM\|HIGH`, `slackMin*`: number, `cause`: string \| null, `tripNumber`: string \| null, `deliveryEta`: ts \| null, `action`: string, `message`: string \| null, `windowFrom`: ts \| null, `windowTo`: ts \| null, `poolDate`: date |
| `PlanningRunCompleted` | 1 | `PlanningRun` | PlanningRunService (approve) | `planningRunId*`: string, `deliveryDate*`: date, `shipments*`: int, `trips*`: int, `unassigned*`: int, `soloCostTotal*`: money \| null, `planCostTotal*`: money \| null, `savings*`: money \| null, `savingsPct*`: number \| null, `kmTotal*`: number, `kmSolo*`: number, `co2KgTotal*`: number, `co2KgSolo*`: number \| null, `solveMillis*`: int \| null, `matrixSource*`: `GRAPHHOPPER\|FALLBACK`, `tripsDetail*`[{`tripId*`: uuid, `tripNumber*`: string, `vehicleType*`: string, `depotId`: string \| null, `shipments*`: int, `sellers*`: int, `plannedKm*`: number, `emptyKm`: number, `plannedCost`: money \| null, `peakFill`{`weight`: number, `floor`: number, `volume`: number}, `co2Kg`: number}] |
| `TripCompleted` | 1 | `Trip` | DriverService.finishTrip | `tripId*`: uuid, `tripNumber*`: string, `vehicleId*`: uuid \| null, `plannedKm*`: number, `actualKm*`: number, `plannedCost*`: money \| null, `actualCost*`: money \| null, `stopsDone*`: int, `stopsFailed*`: int |
| `TransportDocumentIssued` | 1 | `Trip` | DocumentService.issue | `documentId*`: uuid, `number*`: string, `kind*`: `CMR\|LOAD_PLAN\|WZ\|PACKING_LIST\|POD`, `tripId*`: uuid, `tripNumber*`: string, `stop`: int \| null, `shipmentId`: uuid \| null, `shipmentNumber*`: string \| null (shipment documents), `sellerCompanyIds*`: uuid[], `buyerCompanyIds*`: uuid[] (parties: the shipment of a WZ / packing list / POD, every shipment of the trip for CMR / load plan; additive 2026-11-27 — the event is self-contained because CMR / load plan are written in the approval transaction after `ShipmentPlanned` but under another message key) |
| `DockSlotsAssigned` | 1 | `DockSlot` | DockService.publishAssigned | `sellerCompanyId*`: uuid \| null, `warehouseId*`: uuid \| null, `warehouse`: string \| null, `date*`: date, `confirmBy*`: string, `reminder*`: bool, `slots*`[{`slotId*`: uuid, `dock*`: string, `start*`: string, `end*`: string, `tripNumber*`: string}] |
| `DockSlotChanged` | 1 | `DockSlot` | DockService (change request) | `slotId*`: uuid, `sellerCompanyId*`: uuid \| null, `warehouseId*`: uuid \| null, `date*`: date, `requestedStart*`: string, `requestedEnd*`: string, `reason`: string \| null |

## WS-7 additive fields (courier delivery)

`ShipmentPickedUp`, `ShipmentDelivered` and `ShipmentDeliveryFailed` of a shipment handed to an external carrier additionally carry
`courierShipmentId`, `courierNumber` and `trackingNumber`, and carry **no** `tripId` / `tripNumber` / `podId`. `ShipmentDelivered` then has
`receivedBy = "Kurier <PROVIDER>"`, `inFull = true`, `withinWindow = true`. Consumers that read `tripId` must treat it as optional.
