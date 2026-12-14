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
| `inventory-events.schema.json` | `inventory-events` | `inventory-service` | 27 |
| `billing-events.schema.json` | `billing-events` | `billing-service` | 10 |
| `logistics-events.schema.json` | `logistics-events` | `logistic` | 13 |
| `rfq-events.schema.json` | `rfq-events` | `rfq-service` | 8 |
| `user-events.schema.json` | `user-events` | `users` | 9 |
| `integration-events.schema.json` | `integration-events` | `integration-service` | 4 |
| `analytics-events.schema.json` | `analytics-events` (`analytics-events.md`) | `analytics-service` | 2 |
| **Total** | 11 topics | | **91** |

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

Last run (2026-12-06, after `CompanyEntitlementsChanged`): `schemas: 13  payload defs: 90  examples: 90  mutations rejected: 670  real instances: 0` → `OK`.
A cross-check with the `jsonschema` 4.26 library also passed: the metaschema check and all 88 examples. That
library is not a dependency of the script.

## Discrepancies between code and the prose docs — resolved 2026-11-27

The audit of 2026-11-27 found 17 differences. Each was decided against the vault (notes 06, 08, 33–36). Unless a row
says otherwise, the code was right and the prose doc now follows the code.

| # | Item | Decision |
|---|---|---|
| 1 | `OrderRiskReviewDecided.decision` | The code is right: `APPROVE\|REJECT` per vault 36 §6. `order-events.md` is fixed. No consumer reads the field yet. |
| 2 | `FulfilmentStarted`/`ShipmentReady` aggregateType | Docs updated to `FulfilmentOrder`, with aggregateId and key = orderId. |
| 3 | `StockReceived` | **Code fixed** (inventory `StockDocumentService`): the payload now has `offerId` (vault 34 §10) next to `productId` (= offerId, vault 06). `masterProductId` is removed from the doc because it is not in the spec. |
| 4 | `OfferUpserted` 4 shapes | The doc now describes the common core and the extra fields of each producer. **Code fixed:** `ModerationEvents` sent `vatRate` as the string `"23"` and now sends the number `23`, which is the convention. Vault 33 §9 asks for one shape (`listPriceNet: money`, `sellerSku`, `moq`, … from every producer). Unifying the 4 producers is left to the inventory owner; no consumer reads those fields today. |
| 5 | `ShipmentDelivered.shortages[].offerId` always null | **Code defect in logistic** (`DriverService`), not fixed here because logistic is outside this lane. The doc now describes the real shape and flags the defect. |
| 6 | `ShipmentPlanned` | The code matches vault 06 §4 (`planningRunId`, `allocatedCostNet`, `soloCostNet`, no `driverName`). Doc updated. |
| 7 | `ShipmentDeliveryFailed.stage` | The doc now says `PICKUP\|DELIVERY`. A cancellation is reported as `ShipmentCancelled`. Vault 06 §3 still says `stage = CANCELLED`: the logistic owner should either emit it or update the vault. |
| 8 | `PriceContractSaved/Ended` | Doc updated to the code: `ended: bool`, no `buyer`/`created`. |
| 9 | `ProductLogisticsProfileChanged` | Doc updated: it adds `offerId`, `masterProductId`, `moq` and `multiple`, and only CARTON and PALLET levels are sent. |
| 10 | `StockLevelLow` aggregateType `Order` | **Code fixed** (inventory `ReservationService.checkLow`): aggregateType is now `Offer`, aggregateId stays offerId. |
| 11 | `CreateShipments…lines[].qty` decimal string | Documented as is. The logistic consumer parses it, and changing the type would touch logistic. |
| 12 | `ConsumeStock.pickedQty` / `ReserveStock.preferredAllocation` / `expiresAt` | Documented: `pickedQty` is always `[]`, `preferredAllocation` is always present, `expiresAt` can be null. |
| 13 | `IssueInvoices.delivery.vatRate` / `commission.ratePct` / `IssueCreditNote.invoiceKind` | Documented: the rate is fixed at 23, `ratePct` is the first line's rate, and `invoiceKind` is always `GOODS`. |
| 14 | `OrderRiskReviewRequested.tier/reasons`, base fields | Added to the doc. |
| 15 | free-string `reason`/`mode` | The docs mark these enums as informative. |
| 16 | `envelope.producer` naming | Documented in `order-events.md` §0. It is not renamed: the value is `spring.application.name`. |
| 17 | events without prose | They are now listed in `billing-commands.md`, `logistics-commands.md`, `user-events-kyb.md` §2, `integration-events.md` and the new `analytics-events.md`. Vault 36 §6 differs from the analytics producer for `SellerReliabilityScored` (a badge, not booleans) and is missing `ageDays`/`computedAt`. That is noted in the doc and left to the analytics owner. |
