# Topic `billing-commands` (writer: orders only; reader: billing) + expected `billing-events` replies

Conventions (envelope, key = orderId, money, idempotency): see `order-events.md` §0.
aggregateType = `Order`, aggregateId = orderId. Consumer group at billing: `billing`.

## Commands (orders → billing)

| eventType | Natural idempotency key | payload | Reply |
|---|---|---|---|
| `IssueInvoices` | `orderId + kind` | `orderId*`, `orderNumber*`, `seller*{companyId*}`, `buyer*{companyId*}`, `lines*[{offerId*, productId, sku, name*, qty*, unit, unitPriceNet*: money, vatRate*, lineNet*: money, lineVat*: money}]`, `delivery*{priceNet*: money, vatRate*}` (`vatRate` is always `23`: transport is a 23 % service), `goodsNet*: money`, `vat*: money`, `totalGross*: money`, `commission{ratePct, net: money}` (`ratePct` = the **first** line's `commissionRatePct`, not an average, despite `SagaMessages.averageCommissionRate`; per-line rates are in `lines[].commissionRatePct`; `net` = the order's commission), `saleDate*: date`, `paymentDueAt*: ts`, `expectedInvoiceKinds*[GOODS\|TRANSPORT]` (`[GOODS]` when the order's `deliveryMode = SELLER`, see below) | `InvoiceIssued` once per kind in `expectedInvoiceKinds` |
| `CancelInvoices` | `orderId` | `orderId*`, `reason*: string` (free text) | `InvoiceCancelled` per cancelled invoice; billing also refunds all money it still holds for the order (a payment orders has not seen brings no `RefundPayment`), so `RefundCompleted` may follow without that command. A later `RefundPayment` with the same reason only repeats the reply |
| `IssueCreditNote` | `orderId + disputeId` (or `orderId` + reason `ORDER_CANCELLED` for full cancel) | `orderId*`, `invoiceKind*` (always `GOODS`; with `ORDER_CANCELLED` and no dispute billing corrects every paid GOODS/TRANSPORT invoice by its balance and ignores `amountGross`), `amountGross*: money`, `reason*` (`DISPUTE_CREDIT\|DISPUTE_REFUND\|ORDER_CANCELLED`), `disputeId`, `disputeNumber` (human `SPR/yyyy/mm/nnnn`, null outside disputes) | `CreditNoteIssued` |
| `RefundPayment` | `orderId + reason` | `orderId*`, `amount*: money` (gross), `reason*: string` (free text, e.g. `PAYMENT_TIMEOUT`, `DISPUTE_REFUND`) | `RefundCompleted` (for reasons containing `DISPUTE` billing creates a manual finance task, so the reply may come days later; orders does not wait on it — see below) |

`expectedInvoiceKinds` is `["GOODS","TRANSPORT"]`, or `["GOODS"]` when `delivery.priceNet` is 0. COMMISSION invoices (seller ← platform)
are billing's business and are **not** awaited by the saga.

## Replies orders consumes from `billing-events` (producer: billing, key = orderId)

| eventType | payload (orders reads these fields) | orders reaction |
|---|---|---|
| `InvoiceIssued` | `orderId*`, `orderNumber`, `invoiceId*`, `invoiceNumber*`, `kind*` (`GOODS\|TRANSPORT\|COMMISSION`), `issuerCompanyId`, `buyerCompanyId`, `gross*: money`, `dueAt` | stores invoice ref; when all expected kinds arrived: RESERVED → AWAITING_PAYMENT. COMMISSION ignored. Order cancelled → `CancelInvoices` |
| `PaymentReceived` | `orderId*`, `orderNumber`, `invoiceId*`, `invoiceNumber`, `issuerCompanyId`, `paymentId*`, `method`, `amount*: money`, `invoicePaid*: money`, `invoiceBalance*: money` | updates order `paidGross` and invoice paid; PAYMENT_FAILED → AWAITING_PAYMENT |
| `OrderPaymentCompleted` | `orderId*`, `orderNumber`, `sellerCompanyId`, `buyerCompanyId`, `paidTotal*: money`, `completedAt*` | AWAITING_PAYMENT/PAYMENT_FAILED → PAID → IN_PROCESSING; sends `ConfirmReservation` + `CreateShipments` |
| `PaymentFailed` | `orderId*`, `orderNumber`, `invoiceId`, `paymentId`, `failureCode`, `failureMessage` | AWAITING_PAYMENT → PAYMENT_FAILED (deadline unchanged) |
| `InvoiceCancelled` | `orderId*`, `invoiceId*`, `invoiceStatus` (`CANCELLED`; `CORRECTED` for a paid invoice) | invoice ref status CANCELLED |
| `CreditNoteIssued` | `orderId*`, `creditNoteId*`, `creditNoteNumber`, `invoiceId`, `gross*: money`, `invoiceStatus` (`CORRECTED` when the credit note covers the invoice balance, e.g. `ORDER_CANCELLED` of a paid invoice; else the invoice keeps its status) | number shown on the dispute (`creditNoteNumber`); orders sets the invoice ref to `invoiceStatus` |
| `RefundCompleted` | `orderId*`, `amount*: money`, `stripeRefundId` | logged; saga COMPENSATING → DONE |
| `InvoiceOverdue` | `orderId*`, `orderNumber`, `invoiceId*`, `invoiceNumber`, `balance*`, `daysOverdue*` | ignored by saga (risk projection only) |

Additive fields (F-43, 2026-11-26): `orderNumber` (human `ZAM/yyyy/mm/nnnn`, null for invoices without an order) and
`invoiceNumber` on payment events, `issuerCompanyId` on `PaymentReceived`, `sellerCompanyId`/`buyerCompanyId` on
`OrderPaymentCompleted`. orders ignores them; notification uses them so texts show the order/invoice number instead of
the internal UUID and the seller side of `OrderPaymentCompleted` is reachable.

Note: `POST /api/v1/orders/{orderId}/payments` (frontend) belongs to billing; orders does not implement it.

**Dispute refunds:** `RefundPayment{reason: DISPUTE_REFUND}` is fire-and-forget for the saga: the order is CANCELLED and the saga DONE immediately; a later `RefundCompleted` is only logged. Only cancellation refunds (`PAYMENT_TIMEOUT`, buyer/seller cancel) are tracked in the COMPENSATING step with its 10 min resend/alert timeout.

## Other events on `billing-events` (not consumed by orders)

Consumers: analytics (commission facts); inventory for the direct-invoice events (WS-3). Fields from the producers (`schemas/billing-events.schema.json`).

| eventType | v | aggregateType | producer (class) | payload (`*` = always present) |
|---|---|---|---|---|
| `CommissionAccrued` | 1 | `Order` | BillingEventPublisher.commissionAccrued | `orderId*`: uuid, `sellerCompanyId*`: uuid, `goodsNet*`: money, `commissionNet*`: money, `period*`: string |
| `CommissionRateChanged` | 1 | `CommissionRate` | BillingEventPublisher.commissionRateChanged | `categoryId*`: id, `fromRatePct*`: number \| null, `toRatePct*`: number, `validFrom*`: date |
| `DirectInvoiceIssued` | 1 | `SalesOrder` | DirectInvoiceEvents.issued (DirectInvoiceService.issue) | `invoiceId*`: uuid, `invoiceNumber*`: string, `kind*`: `PROFORMA\|ADVANCE\|DIRECT\|DIRECT_CORRECTION`, `faKind*`: string \| null (null for PROFORMA), `companyId*`: uuid (the issuer), `salesOrderId*`: uuid, `salesOrderNumber*`: string \| null (a DRAFT has none), `counterpartyId*`: uuid \| null, `issuedAt*`: ts, `gross*`: money, `coveredByAdvances*`: bool, `lines*`: `[{orderLineId*: uuid, baseQuantity*: int}]` |
| `DirectInvoiceCancelled` | 1 | `SalesOrder` | DirectInvoiceEvents.cancelled (DirectInvoiceService.cancel) | as `DirectInvoiceIssued` without `issuedAt`, with `cancelledAt*`: ts |
| `InvoiceKsefStatusChanged` | 1 | `SalesOrder` (`Invoice` when the invoice has no order) | KsefEvents.statusChanged (KsefSubmissionProcessor, KsefSubmissions.retry) | `invoiceId*`: uuid, `invoiceNumber*`: string, `kind*`: `PROFORMA\|ADVANCE\|DIRECT\|DIRECT_CORRECTION`, `companyId*`: uuid, `salesOrderId*`: uuid \| null, `ksefStatus*`: `NOT_APPLICABLE\|PENDING\|SENT\|ACCEPTED\|REJECTED`, `ksefNumber*`: string \| null, `errorCode*`: string \| null (set only with `REJECTED`), `coveredByAdvances*`: bool \| null |

**Direct invoice events (WS-3).** A company's own invoice to its customer; `InvoiceIssued` is never sent for it. Written through the outbox in the transaction of the invoice change. `DirectInvoiceIssued` and `DirectInvoiceCancelled` use aggregate `SalesOrder`, Kafka key = `salesOrderId` (per-order ordering for inventory), tenant = the issuing company. `InvoiceKsefStatusChanged` is about one invoice but uses the same key, `salesOrderId` (aggregate `SalesOrder`, aggregateId = the order), so that inventory sees it in order with the other events of the order; only an invoice without an order (not issued by WS-3) is keyed by `invoiceId` (aggregate `Invoice`). No `orderId`, `buyerCompanyId` or `sellerCompanyId` on purpose: this is not a marketplace order.

- **Sign convention.** `lines[].baseQuantity` is the signed change of the invoiced base-unit quantity of the order line: positive on a DIRECT invoice, negative on a quantity-reducing DIRECT_CORRECTION. `DirectInvoiceCancelled` carries the negated deltas of the cancelled invoice (a cancelled DIRECT of 6 sends `-6`), so a consumer only adds. PROFORMA and ADVANCE send `lines: []`.
- **`coveredByAdvances`** is authoritative only on ADVANCE events and on corrections of an advance (`kind = DIRECT_CORRECTION`, `faKind = KOR_ZAL`), issued and cancelled: it is the current advance coverage of the order, the advances counted at their amounts after their corrections. Consumers ignore it on other kinds. A PROFORMA event changes nothing.
- **Corrections.** A DIRECT_CORRECTION of a VAT or settlement invoice (`faKind` `KOR`/`KOR_ROZ`) carries, per corrected order line, the signed change of its invoiced base quantity (after − before; a price-only correction sends no line); its `DirectInvoiceCancelled` carries the negated change. A KOR_ZAL sends `lines: []`.
- **`InvoiceKsefStatusChanged`** is written once per actual change of an invoice's `ksef_status` after its issue (the status an invoice is issued with — `PENDING` or `NOT_APPLICABLE` — is not announced by any event; clients read it from the invoice view): `PENDING → SENT → ACCEPTED` on the way, `REJECTED` with `errorCode` (KSeF's code, e.g. `KSEF_450`, or, when the job gave up, `KSEF_UNREACHABLE` — always after 24 h without KSeF taking the document, whatever the last error was; that error is named in the invoice's error text — / `KSEF_DUPLICATE_UNRESOLVED` / `KSEF_XML_MISMATCH`), `REJECTED → PENDING` on a manual retry, `SENT → PENDING` when KSeF asks for the document again (status 500/550). A poll that leaves the status unchanged sends nothing. `coveredByAdvances` is non-null only when an ADVANCE or a KOR_ZAL moves into or out of `REJECTED`: it is then the order's coverage after the change as the advance ledger computes it, under the order's lock, and authoritative like on the ADVANCE events; null on every other change. A REJECTED ADVANCE does not count toward the coverage, so its event may move it. A KOR_ZAL counts in the ledger while it is not cancelled, whatever its KSeF status, so its event repeats the unchanged coverage. A REJECTED KOR_ZAL (or ADVANCE) is unresolved: billing refuses a VAT or settlement invoice of the order (409 `INVOICE_KSEF_UNRESOLVED`) and a further correction of the advance until it is sent again (it then counts as before) or cancelled (its `DirectInvoiceCancelled` carries the coverage without it).
- **Consumer:** inventory (`InvoiceEventsListener`, group `inventory-trade-invoicing`) adds the deltas to `sales_order_lines.invoiced_base` and recomputes `sales_orders.invoice_status`; from `InvoiceKsefStatusChanged` it takes only a non-null `coveredByAdvances` (sets `sales_orders.advance_covered`, recomputes). Other services ignore these events.
- **`gross` and the order's advances (WS-4).** inventory also reads `gross.amount` of the `DirectInvoiceIssued` / `DirectInvoiceCancelled` events of kind `ADVANCE` and of kind `DIRECT_CORRECTION` with `faKind = KOR_ZAL` (whose `gross` is signed: negative for a correction that lowers the advance) and keeps their sum in `sales_orders.advance_gross`: issued → `+gross`, cancelled → `−gross`. Every other kind and `InvoiceKsefStatusChanged` leave it unchanged (a KSeF-rejected advance keeps the order until it is cancelled). While `advance_gross > 0` the order cannot be cancelled (409 `SALES_ORDER_HAS_ADVANCES`). No event or field is added; idempotency is the existing `processed_events`.

**Seller delivery (WS-6 §5.13, §19.1, additive, `eventVersion` 1).** When the order is carried by the seller's own fleet
(`order-events.deliveryMode = SELLER`), `IssueInvoices` carries the delivery as one more entry of `lines`:
`offerId = "DELIVERY"`, `name = "Dostawa transportem sprzedawcy — zamówienie {orderNumber}"`, `qty = 1`, `unit = "usł."`,
`unitPriceNet = lineNet` = the quote price, `vatRate = 23`, `commissionRatePct = 0`, `commissionNet = 0.00`, `lineVat`;
`delivery.priceNet = 0.00` and `expectedInvoiceKinds = [GOODS]`. Billing therefore issues one GOODS invoice from the
seller with this line and no platform TRANSPORT invoice; `commission.net` (= the order's commission) is computed on the
goods lines only. Example (spec §14.2): 10 × 18,00 + delivery 78,48 → GOODS netto 258,48, VAT 59,45, brutto 317,93,
commission 9,00. Billing code is unchanged.
