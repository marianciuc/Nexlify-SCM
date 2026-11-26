# Topic `logistics-commands` (writer: orders only; reader: logistic) + expected `logistics-events` replies

Conventions (envelope, key = orderId, money, idempotency): see `order-events.md` §0.
aggregateType = `Order`, aggregateId = orderId. Consumer group at logistic: `logistic`.

## Commands (orders → logistic)

| eventType | Natural idempotency key | payload | Reply |
|---|---|---|---|
| `CreateShipments` | `orderId + warehouseId` | `orderId*`, `orderNumber*`, `sellerCompanyId*`, `buyerCompanyId*`, `buyerName`, `sellerName`, `pickups*[{warehouseId*, lines*[{offerId*, productId, sku, name, qty*}]}]` (one entry per warehouse of the reservation allocations → one shipment each), `dropOff*{locationId*, lat, lon, address}` (`lat`/`lon` = users location `geo` captured at checkout, null when unknown, e.g. RFQ awards), `window*{from: ts, to: ts}`, `quoteId` (nullable for RFQ/import orders), `deliveryPriceNet*: money` | `ShipmentsCreated` |
| `CancelShipments` | `orderId` | `orderId*`, `reason*` | `ShipmentCancelled` per removed shipment (none for already picked-up) |

## Replies orders consumes from `logistics-events` (producer: logistic, key = orderId)

Events with `kind = "TRANSFER"` are ignored by orders. `kind` absent = `ORDER`.

| eventType | payload (orders reads these fields) | orders reaction |
|---|---|---|
| `ShipmentsCreated` | `orderId*`, `shipments*[{shipmentId*, shipmentNumber, warehouseId*}]` | stores shipment projection (status CREATED), pendingShipments = N |
| `ShipmentPlanned` | `orderId*`, `shipmentId*`, `tripId*`, `tripNumber`, `driverName`, `pickupEta`, `deliveryEta` | projection only (status unchanged) |
| `ShipmentPickedUp` | `orderId*`, `shipmentId*`, `tripId`, `tripNumber`, `pickedUpAt*`, `warehouseId` | shipment PICKED_UP; sends `ConsumeStock`; when all picked up: IN_PROCESSING → SHIPPED |
| `ShipmentDelivered` | `orderId*`, `shipmentId*`, `deliveredAt*`, `podId`, `inFull*: bool`, `shortages[{offerId, qty}]`, `withinWindow*: bool`, `receivedBy` | shipment DELIVERED; when all delivered: SHIPPED → DELIVERED (any `inFull=false` → DISPUTED with system dispute) |
| `ShipmentDeliveryFailed` | `orderId*`, `shipmentId*`, `stage*` (`PICKUP\|DELIVERY\|CANCELLED`), `reason*`, `attempt`, `willRetry*: bool` | `willRetry=false` and stage DELIVERY while SHIPPED → DISPUTED (UNDELIVERABLE); else logged |
| `ShipmentCancelled` | `orderId*`, `shipmentId*`, `previousStatus` | shipment CANCELLED (compensation bookkeeping) |
