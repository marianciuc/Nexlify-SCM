# Kafka event JSON Schemas (JSON Schema 2020-12)

Machine-readable counterpart of the prose contracts in `docs/contracts/events/*.md`. The schemas come from the
**Java producers**, meaning every `OutboxWriter.write(...)` call site in `backend/*/src/main`. Each payload's
`description` names the producing class and method. The prose docs were used only to cross-check.

| File | Topic / content | Producer (`envelope.producer`) | eventTypes |
|---|---|---|---|
| `common.schema.json` | shared `$defs`: `uuid`, `id`, `timestamp`, `date`, `decimalString`, `money` | — | — |
| `envelope.schema.json` | `EventEnvelope` v1 (platform-commons `messaging/EventEnvelope.java`) | — | — |
| `order-events.schema.json` | `order-events` | `orders` | 8 |
| `inventory-commands.schema.json` | `inventory-commands` | `orders` | 4 |
| `billing-commands.schema.json` | `billing-commands` | `orders` | 4 |
| `logistics-commands.schema.json` | `logistics-commands` | `orders` | 2 |
| `inventory-events.schema.json` | `inventory-events` | `inventory-service` | 25 |
| `billing-events.schema.json` | `billing-events` | `billing-service` | 10 |
| `logistics-events.schema.json` | `logistics-events` | `logistic` | 13 |
| `rfq-events.schema.json` | `rfq-events` | `rfq-service` | 8 |
| `user-events.schema.json` | `user-events` | `users` | 8 |
| `integration-events.schema.json` | `integration-events` | `integration-service` | 4 |
| `analytics-events.schema.json` | `analytics-events` (no prose doc yet) | `analytics-service` | 2 |
| **Total** | 11 topics | | **88** |

notification and Gateway produce no events (they have no `OutboxWriter` call sites).

## Structure

- Each topic schema is `allOf: [envelope, {eventType ∈ topic list, producer = const}, if eventType = X then
  {eventVersion = const, aggregateType ∈ […], payload = #/$defs/X} …]`. So one file validates the full Kafka message
  value of that topic.
- `required` means the producer always writes the key and the prose contract treats it as mandatory. A field that
  the code can set to `null` is typed `[T, "null"]` or `anyOf [T, null]`. Payloads stay open, with no
  `additionalProperties: false`, because consumers must ignore unknown fields and fields are only ever added.
- Type mapping (Jackson 3): `java.util.UUID` → `uuid`; ids held as `String` in Java → `id` (non-empty string, not
  always a UUID); `Instant` → `timestamp`; `LocalDate`/`toString()` dates → `date`; platform-commons `Money` →
  `money` `{amount: "123.40", currency}`; inventory `Dec.money(...)`/`toPlainString()` → `decimalString`.
- Every topic schema has `examples[]` with one synthetic envelope per eventType.

## How to validate

```bash
python3 docs/contracts/events/schemas/validate_schemas.py              # structural + examples + mutation test
python3 docs/contracts/events/schemas/validate_schemas.py --instances dump.jsonl   # + real envelopes
```

The script uses only the stdlib. It checks:
- every file is valid JSON with `$schema` 2020-12 and a unique `$id`;
- every `$ref` resolves, both local and cross-file;
- every `required` key is in `properties`, every `type` is a valid type name, and every pattern compiles;
- every example validates;
- dropping any required payload field, or using an unknown `eventType`, makes the instance fail.

Use `--instances` for real messages, one JSON object per line: `{"topic": "...", "envelope": {...}}`, or bare
envelopes together with `--topic`. This can be a dump of `outbox_events.payload`. It exits with 1 on any failure.
To regenerate after a producer change, edit the catalogue in `generate_schemas.py`, run it, then run the validator.

Last run (2026-11-27): `schemas: 13  payload defs: 88  examples: 88  mutations rejected: 642  real instances: 0` → `OK`.
A cross-check with the `jsonschema` 4.26 library also passed: the metaschema check and all 88 examples. That
library is not a dependency of the script.

## Discrepancies found between code and the prose docs

The schemas follow the code. Items marked ⚠ can break a consumer that was written to the prose doc.

1. ⚠ `OrderRiskReviewDecided.decision`: the code emits `APPROVE|REJECT` (`RiskReviewService` lines 108/122/139). The
   doc says `APPROVED|REJECTED`.
2. ⚠ `FulfilmentStarted` / `ShipmentReady`: the envelope has `aggregateType = "FulfilmentOrder"`
   (`FulfilmentService.AGGREGATE`), with `aggregateId` = orderId. `inventory-events.md` §3 says `Order`.
3. ⚠ `StockReceived`: the doc lists `offerId*` and `masterProductId`. The code (`StockDocumentService`, PZ line) emits
   only `productId` (= offerId), plus `warehouseId, batchNumber, qty, expiryDate, documentId, unitCostNet`.
4. ⚠ `OfferUpserted` has 4 producers with 4 shapes:
   - `PricingSupport.publishOfferUpserted`: `netPrice`, `tiers`.
   - `SellerOfferService`: `netPrice`, `actor`.
   - `ImportService`: `netPrice`, `source=IMPORT`.
   - `ModerationEvents.offerUpserted`: no `netPrice`. It sends `listPriceNet`, `sellerSku`, `vatRate` as the string
     `"23"` (the convention says number), `moq`, `orderMultiple` and `leadTimeDays`.

   The doc marks `netPrice*` as required, so the schema makes `netPrice` optional.
5. ⚠ `ShipmentDelivered.shortages[]`: the code sends `{sscc, offerId: null, qty, kind}`, and `offerId` is always null
   (`DriverService` ~line 444). The doc says `[{offerId, qty}]`, so orders cannot match a shortage to an order line.
6. ⚠ `ShipmentPlanned`: the doc lists `driverName`, but the code does not emit it. The code adds `planningRunId` (a
   numeric id as a string), `deliveryDate`, `allocatedCostNet` and `soloCostNet`.
7. `ShipmentDeliveryFailed.stage`: the doc allows `CANCELLED`, but the only producer (`DriverService.failDelivery`)
   emits only `PICKUP|DELIVERY`.
8. `PriceContractSaved/Ended`: the doc lists `buyer*` and `created`. The code has neither and sends
   `ended: bool` instead.
9. `ProductLogisticsProfileChanged`: the code also sends `offerId`, `masterProductId`, `moq` and `multiple`.
   `packaging[]` always contains CARTON and PALLET levels, never UNIT.
10. `StockLevelLow`: the envelope has `aggregateType = "Order"` with `aggregateId` = offerId, because
    `ReservationService.AGGREGATE` is reused. The doc says the key is offerId but does not mention this odd aggregate
    type.
11. `CreateShipments.pickups[].lines[].qty` is a **decimal string** (`BigDecimal.stripTrailingZeros().toPlainString()`).
    `qty` is an integer in `ReserveStock`, `IssueInvoices` and `OrderSubmitted`.
12. `ConsumeStock.pickedQty` is always `[]`, because orders never sends partial picks. `ReserveStock.preferredAllocation`
    is always present, possibly as `[]`. `ReserveStock.expiresAt` is `paymentDueAt` and can be null.
13. `IssueInvoices.delivery.vatRate` is hard-coded to `23`. `commission.ratePct` is the first line's rate, despite
    the method name `averageCommissionRate`. `IssueCreditNote.invoiceKind` is always `GOODS`.
14. `OrderRiskReviewRequested` adds `tier` and `reasons` (a copy of `rules`). Every order event carries
    `orderNumber`, `buyerCompanyId` and `sellerCompanyId` through `SagaMessages.base`. These additions are harmless.
15. `OrderCancelled.reason`, `CancelInvoices.reason` and `RefundPayment.reason` are free strings in the code. The doc
    enum is only informative, so the schema types them as `string`. `RfqAwarded.mode` is also a free string (doc:
    `Total|PerItem`), and `deliveryQuoteId` is always null.
16. `envelope.producer` = `spring.application.name`, and the naming is inconsistent: `users`, `orders`, `logistic`
    vs `inventory-service`, `billing-service`, `rfq-service`, `integration-service`, `analytics-service`.
17. **Events in the code with no prose contract.** The schemas are the only description of these:
    - billing: `CommissionAccrued`, `CommissionRateChanged`.
    - logistics: `SealMismatchDetected`, `DeliveryRiskChanged` (two producers in `OperationsService`),
      `PlanningRunCompleted`, `TripCompleted`, `TransportDocumentIssued`, `DockSlotsAssigned`, `DockSlotChanged`.
    - user-events: `CompanyRegistered`, `CompanyVerified`, `CompanyUnblocked`, `UserInvited`, `UserRolesChanged`.
    - integration: `ImportJobCompleted`, `ImportJobFailed`, `OutboundDeliveryFailed`. They are mentioned as
      "unchanged" but their fields are not listed.
    - the whole `analytics-events` topic: `CompanyRiskScored`, `SellerReliabilityScored`.
