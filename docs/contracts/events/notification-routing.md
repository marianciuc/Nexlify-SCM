# Consumer `notification` — topics, groups and routes

Source: vault note 12 §2 (matrix, edition 2), §4 (ADR-017), §5. Code: `NotificationRouter` + `EditionTwoRoutes`
(routes), `DomainEventsConsumer` (shared groups), `LiveFanoutConsumer` (per-pod live push),
`i18n/notifications_{pl,en,ru}.properties` (texts). Field names as in `schemas/*.schema.json`.

## 1. Topics and consumer groups

| topic | group (shared, stores rows + e-mails) | offset reset | purpose |
|---|---|---|---|
| `order-events`, `billing-events`, `logistics-events` | `notification` | `earliest` | edition-1 routes + `OrderRiskReview*`, `TransportDocumentIssued` |
| `user-events` | `notification` (consumer `notification-recipients`) | `earliest` | recipient projection only (`User*` events) |
| `rfq-events` | `notification-rfq` | `latest` | tenders |
| `user-events` | `notification-users` | `latest` | company status, KYB |
| `integration-events` | `notification-integration` | `latest` | imports, webhooks |
| `inventory-events` | `notification-inventory` | `latest` | low stock, stock documents, rebalance, catalog |
| `analytics-events` | `notification-analytics` | `latest` | seller reliability |
| all of the above except the `User*` projection | `notification-ws-${POD_NAME}` (one per pod) | `latest` | live STOMP push of the stored rows (ADR-017) |

Topics added after the first release start at `latest`, so the topic history is not replayed as new notifications.
Idempotency: `processed_events (event_id, consumer = 'notification')` + `UNIQUE (source_event_id, recipient_user_id)`.

## 2. Edition-2 routes

Recipients = company + roles, resolved by the local `recipients` projection. `ANY` = every company that has users with the
role. Platform roles live in the platform company (`nexlify.notification.platform-company-id`).

| event | recipients | type / category | WS | e-mail | template |
|---|---|---|:-:|:-:|---|
| `RfqPublished` | `invitedSellerIds[]` ∪ `matchedSellerIds[]` (CATEGORIES): SALES_MANAGER, COMPANY_ADMIN; none of them + `public=true` → ANY SALES_MANAGER | RFQ / rfq | ✓ | ✓ | `rfq-invitation` |
| `BidSubmitted` | `buyerCompanyId`: PURCHASER, COMPANY_ADMIN | RFQ / rfq | ✓ | — | `bid-received` |
| `RfqAwarded` | `sellerCompanyId` (winner, `rfq-result.won`) + `notAwardedSellerIds[]` (losers, `rfq-result.lost`, last award of a decision only): SALES_MANAGER, COMPANY_ADMIN | RFQ / rfq | ✓ | ✓ | `rfq-result` |
| `CounterOfferSent` | `sellerCompanyId`: SALES_MANAGER | RFQ / rfq | ✓ | ✓ | `rfq-counter` |
| `CounterOfferAnswered` | `buyerCompanyId`: PURCHASER, COMPANY_ADMIN | RFQ / rfq | ✓ | — | `rfq-counter-answer` |
| `CompanyVerified`, `CompanyBlocked` | `companyId`: COMPANY_ADMIN (also cancels queued KYB reminders) | ORDER·ALERT / risk | ✓ | ✓ | `company-status` |
| `CompanyVerificationChecked` | platform: VERIFICATION_OFFICER | ALERT / risk | ✓ | — | `kyb-review` |
| `CompanyReverificationRequired` | `companyId`: COMPANY_ADMIN | ALERT / risk | ✓ | ✓ now + `dueAt`−7 d, −1 d | `kyb-reverify` |
| `ImportJobCompleted` | `companyId`: COMPANY_ADMIN | ORDER (ALERT if `rowsFailed>0`) / orders | ✓ | only if `rowsFailed>0` | `integration-status` |
| `ImportJobFailed`, `OutboundDeliveryFailed` | `companyId`: COMPANY_ADMIN | ALERT / orders | ✓ | ✓ | `integration-status` |
| `StockLevelLow` | `sellerCompanyId`: WAREHOUSE_OPERATOR + `notify[]` (WSV→WAREHOUSE_SUPERVISOR, SAL→SALES_MANAGER, OWN→COMPANY_ADMIN) | STOCK / orders | ✓ | hourly digest | `low-stock` |
| `BatchRecalled` (BL-50) | `sellerCompanyId` (else envelope `tenantId`): SALES_MANAGER, COMPANY_ADMIN, WAREHOUSE_SUPERVISOR → `/supplier/inventory/batches/{batchId}`; every `affectedBuyerCompanyIds[]`: COMPANY_ADMIN → `/buyer/orders` | STOCK / orders (seller), ALERT / orders (buyers) | ✓ | — | `batch-recall` (`batch-recall.seller`, `batch-recall.buyer`) |
| `GoodsReceiptPosted`, `CostAdjusted` | `ownerCompanyId` (CostAdjusted: envelope `tenantId`): WAREHOUSE_SUPERVISOR, COMPANY_FINANCE | STOCK / orders | ✓ | — | `stock-document` |
| `RebalanceProposed` | `ownerCompanyId`: WAREHOUSE_SUPERVISOR | STOCK / orders | ✓ | daily digest 17:00 | `rebalance-proposal` |
| `ProductProposalDecided` (`APPROVED`, `LINKED`, `REJECTED`) | `proposerCompanyId`: SALES_MANAGER | STOCK / orders | ✓ | ✓ | `catalog-proposal` |
| `MasterProductMerged` | `offerMoves[].sellerCompanyId`: SALES_MANAGER | STOCK / orders | ✓ | — | `catalog-merged` |
| `OrderRiskReviewRequested` | platform: FINANCE_OFFICER | ALERT / risk | ✓ | ✓ | `risk-review` |
| `OrderRiskReviewDecided` | `buyerCompanyId`: PURCHASER, COMPANY_ADMIN | ORDER·ALERT / risk | ✓ | ✓ | `risk-decision` |
| `SellerReliabilityScored` (`badge` LOW / EXCLUDED) | `companyId`: COMPANY_ADMIN | ALERT / risk | ✓ | ✓ | `seller-reliability` |
| `TransportDocumentIssued` | parties from the payload (`sellerCompanyIds[]`, `buyerCompanyIds[]`; older events without them: the `ShipmentPlanned` projection): WZ, packing list → seller; POD → seller + buyer; CMR (trip) → sellers + buyers; load plan → sellers | LOGISTICS / orders | ✓ | — | `transport-document` |

### Recipients of `logistics-events` (WS-6)

The envelope `tenantId` of `logistics-events` is the carrier and is never a recipient. Shipment events (`ShipmentPlanned`,
`ShipmentPickedUp`, `ShipmentDelivered`, `ShipmentDeliveryFailed`, `SealMismatchDetected`, `DeliveryRiskChanged`) go to
`buyerCompanyId` and `sellerCompanyId` of the payload, exactly as before; events with `kind = DIRECT` produce no notification.
Carrier staff routes (dispatchers: `ShipmentDeliveryFailed`, `SealMismatchDetected`, `DeliveryRiskChanged`; planners:
`PlanningRunCompleted`) address the platform company and fire only when `carrierKind` is `PLATFORM` or absent: a partner's
staff get no platform notifications in WS-6, and a partner that is also the seller is notified once, as the seller.

Texts: pl/en/ru, chosen by `recipients.locale` (set from `Accept-Language` on STOMP CONNECT, the SPA sends its UI
language); no amounts or bank data (note 12 §8).

## 3. Events of these topics without a notification (deliberate)

| topic | events |
|---|---|
| `rfq-events` | `BidWithdrawn` |
| `user-events` | `UserRolesChanged` (projection only), `CompanyRegistered`, `CompanyUnblocked`; `UserInvited` feeds the projection — its `user-invite` e-mail (note 12 §2) is not part of the edition-2 gap (note 12 §11) and is not routed yet |
| `integration-events` | `RegistryCheckCompleted` (consumer = users only, personal data) |
| `inventory-events` | saga replies (`Stock*`), `StockReceived`, `StockAdjusted`, `StockTransfer*`, `FulfilmentStarted`, `ShipmentReady`, `WarehouseUpserted`, `MasterProductUpserted`, `ProductProposed`, `OfferUpserted`, `OfferMarginOverridden`, `ProductLogisticsProfileChanged`, `PriceContract*`; `ProductProposalDecided` with `AUTO_LINKED` / `PROVISIONAL_CREATED` (answer to the seller's own submit) |
| `analytics-events` | `CompanyRiskScored`; `SellerReliabilityScored` with badge NEW / OK |
| `order-events` | `OrderCompleted`, `OrderDisputeResolved` (not in the matrix) |

## 4. Producer gaps (resolved 2026-11-27)

| gap | resolution |
|---|---|
| `RfqAwarded` did not name the losing bidders | rfq sends `notAwardedSellerIds[]` on the last award of a decision (`[]` on the others; a re-award does not repeat earlier losers) → `rfq-result.lost` |
| `RfqPublished` with `visibility = CATEGORIES` did not name the matched sellers | rfq sends `matchedSellerIds[]` (category match, same rule as the reach count, minus the invited) → `rfq-invitation` |
| `MasterProductMerged.offerMoves[]` had no `sellerCompanyId` | inventory sends `offerMoves[].sellerCompanyId` (owner of the moved offer) → `catalog-merged` |
| `TransportDocumentIssued` (CMR / load plan) could be consumed before the trip's `ShipmentPlanned` (other message key) → no parties | the event is self-contained: logistic sends `sellerCompanyIds[]`, `buyerCompanyIds[]`, `shipmentNumber`; notification uses them when present and falls back to the projection for older events. (The outbox already writes `ShipmentPlanned` first — relay orders by `seq` — but per-key partitions do not keep that order across keys.) |

Still open: `catalog-sla` (moderation queue SLA) is not an event of the topics above; not routed. (`BatchRecalled` is routed since BL-50, 2026-11-28.)
