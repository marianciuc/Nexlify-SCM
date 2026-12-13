#!/usr/bin/env python3
"""Generates docs/contracts/events/schemas/*.schema.json from a compact catalogue derived from the Java producers
(OutboxWriter call sites in backend/*/src/main; class/method named in each payload description).
Usage: python3 generate_schemas.py [OUT_DIR]   then   python3 validate_schemas.py

Field DSL: key ending with '*' = required; value tokens:
  uuid | id (non-empty string id) | str | int | num | bool | ts | date | money | dec (decimal string) | any | obj
  'enum:A|B' ; suffix '?' = nullable ; [spec] = array ; {..} = nested object.
"""
import json
import os
import sys

BASE = "https://nexlify-scm.example/contracts/events/schemas/"
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.abspath(__file__))

STATUS = "DRAFT|SUBMITTED|RESERVED|CANCELLED_OUT_OF_STOCK|AWAITING_PAYMENT|PAID|PAYMENT_FAILED|IN_PROCESSING|SHIPPED|DELIVERED|COMPLETED|CANCELLED|DISPUTED"
C = "common.schema.json#/$defs/"


def prim(tok):
    nullable = tok.endswith("?")
    t = tok[:-1] if nullable else tok
    if t.startswith("enum:"):
        vals = t[5:].split("|")
        s = {"type": "string", "enum": vals}
        if nullable:
            s = {"type": ["string", "null"], "enum": vals + [None]}
        return s
    simple = {"str": "string", "int": "integer", "num": "number", "bool": "boolean", "obj": "object"}
    if t in simple:
        return {"type": [simple[t], "null"] if nullable else simple[t]}
    if t == "any":
        return {}
    refs = {"uuid": "uuid", "id": "id", "ts": "timestamp", "date": "date", "money": "money", "dec": "decimalString"}
    if t in refs:
        r = {"$ref": C + refs[t]}
        return {"anyOf": [r, {"type": "null"}]} if nullable else r
    raise ValueError(tok)


class D:
    """spec with a `description` (emitted after the spec's own keys)."""
    def __init__(self, spec, description=None, example=True):
        self.spec, self.description, self.example = spec, description, example


class Raw:
    """literal JSON-schema fragment (not synthesized into examples)."""
    def __init__(self, schema, example=False):
        self.schema, self.example = schema, example


def conv(spec):
    if isinstance(spec, Raw):
        return spec.schema
    if isinstance(spec, D):
        c = conv(spec.spec)
        return {**c, "description": spec.description} if spec.description else c
    if isinstance(spec, str):
        return prim(spec)
    if isinstance(spec, list):
        return {"type": "array", "items": conv(spec[0])}
    if isinstance(spec, tuple):  # (spec, nullable-flag) for nullable arrays/objects
        inner = conv(spec[0])
        return {"anyOf": [inner, {"type": "null"}]}
    if isinstance(spec, dict):
        props, req = {}, []
        for k, v in spec.items():
            name = k.rstrip("*")
            if k.endswith("*"):
                req.append(name)
            props[name] = conv(v)
        s = {"type": "object", "properties": props}
        if req:
            s["required"] = req
        return s
    raise ValueError(spec)


# ------------------------------------------------------------------------------ example synthesis
def example(spec, key=""):
    if isinstance(spec, (D, Raw)):  # example=True: synthesized; a literal value: used as is
        return example(spec.spec, key) if spec.example is True else spec.example
    if isinstance(spec, list):
        return [example(spec[0], key)]
    if isinstance(spec, tuple):
        return example(spec[0], key)
    if isinstance(spec, dict):
        return {k.rstrip("*"): example(v, k.rstrip("*")) for k, v in spec.items()
                if not (isinstance(v, (D, Raw)) and v.example is False)}
    t = spec.rstrip("?")
    if t.startswith("enum:"):
        return t[5:].split("|")[0]
    return {
        "uuid": "3f2b8c1e-0a4d-4c6e-9b7a-1d2e3f405162", "id": "3f2b8c1e-0a4d-4c6e-9b7a-1d2e3f405162",
        "str": key or "text", "int": 1, "num": 23, "bool": True, "obj": {}, "any": "x",
        "ts": "2026-11-26T09:30:00Z", "date": "2026-11-26", "money": {"amount": "1234.50", "currency": "PLN"},
        "dec": "12.40",
    }[t]


# ------------------------------------------------------------------------------ catalogue
ORDER_BASE = {"orderId*": "uuid", "orderNumber*": "str", "buyerCompanyId*": "uuid", "sellerCompanyId*": "uuid",
              "deliveryMode": "enum:PLATFORM|SELLER"}
ORDER_LINE = {"offerId*": "id", "productId": "id?", "sku": "str?", "name": "str?", "qty*": "int",
              "unitPriceNet*": "money", "vatRate*": "num", "lineNet*": "money", "priceSource": "str?",
              "masterProductId": "id?", "categoryId": "id?", "unit": "str?", "commissionRatePct": "num?",
              "commissionNet": "money?", "unitCostEstimateNet": "money?"}
WINDOW = {"from": "ts?", "to": "ts?"}

SHIP_BASE = {"orderId": "uuid?", "orderNumber": "str?", "shipmentId*": "uuid", "shipmentNumber*": "str",
             "kind*": "enum:ORDER|TRANSFER|DIRECT", "transferId": "uuid", "warehouseId": "uuid?",
             "buyerCompanyId": "uuid?", "sellerCompanyId": "uuid?"}
# WS-6 fields: in the schemas, not in the synthesized examples
CARRIER = {"carrierCompanyId": D("uuid", example=False), "carrierKind": D("enum:PLATFORM|PARTNER",
           "PLATFORM when carrierCompanyId is the platform carrier, else PARTNER; absent in events before WS-6 = platform",
           example=False)}
DIRECT_SALE = {"salesOrderId": D("uuid?", "kind = DIRECT only (WS-6)", example=False),
               "salesOrderNumber": D("str?", "kind = DIRECT only (WS-6)", example=False)}
SHIP_TAIL = {**CARRIER, **DIRECT_SALE}
RFQ_BASE = {"rfqId*": "uuid", "rfqNumber*": "str", "buyerCompanyId*": "uuid"}
COMPANY_BASE = {"companyId*": "uuid", "name*": "str", "city": "str?", "capabilities*": ["str"], "taxId*": "str?"}
USER_BASE = {"userId*": "uuid", "companyId*": "uuid?", "email*": "str", "roles*": ["str"], "active*": "bool",
             "status": Raw({"enum": ["INVITED", "ACTIVE", "DEACTIVATED"]}), "changedByEmail": Raw({"type": "string"}),
             "name": Raw({"type": "string"}), "phone": Raw({"type": "string"})}
TRANSFER_BASE = {"transferId*": "uuid", "number*": "str", "ownerCompanyId*": "uuid", "offerId*": "uuid",
                 "fromWarehouseId*": "uuid", "toWarehouseId*": "uuid", "qty*": "int", "documentNo*": "str"}
PRICE_CONTRACT = {"contractId*": "uuid", "number*": "str", "sellerCompanyId*": "uuid", "buyerCompanyId": "uuid?",
                  "validFrom*": "date", "validTo*": "date", "ended*": "bool",
                  "lines*": [{"offerId*": "uuid", "netPrice*": "dec", "minQty*": "int"}]}
PACK_LEVEL = {"level*": "enum:UNIT|CARTON|PALLET", "unitsPerLevel*": "int", "palletType": "str?", "lengthMm": "int?",
              "widthMm": "int?", "heightMm": "int?", "grossWeightKg*": "dec", "stackable*": "bool",
              "maxStackLayers": "int?", "thisSideUp*": "bool", "fragile*": "bool"}
STOCK_LINE = {"offerId*": "uuid", "masterProductId": "uuid?", "batchNumber*": "str?", "expiryDate": "date?",
              "qty*": "int", "unitCostNet*": "dec", "reason": "str?"}

UUID_EX = "3f2b8c1e-0a4d-4c6e-9b7a-1d2e3f405162"
PARTNER = "Hurtownia Północ"

# topic -> (title, producer service, file in docs, events{eventType: (aggregateTypes, version, where, payload)})
TOPICS = {
    "order-events": ("orders", "order-events.md", {
        "OrderSubmitted": (["Order"], 1, "SagaMessages.orderSubmitted", {**ORDER_BASE,
            "buyerName": "str?", "sellerName": "str?", "deliveryCity": "str?", "checkoutGroupId": "uuid?",
            "source*": "enum:CHECKOUT|IMPORT|RFQ", "lines*": [ORDER_LINE], "goodsNet*": "money",
            "deliveryPriceNet*": "money", "commissionNet*": "money", "totalGross*": "money", "deliveryWindow*": WINDOW,
            "deliveryLocationId*": "id?", "riskTier": "str?", "rfqAwardId": "uuid?", "rfqId": "uuid?"}),
        "OrderStatusChanged": (["Order"], 1, "SagaMessages.statusChanged", {**ORDER_BASE,
            "from": "enum:" + STATUS + "?", "to*": "enum:" + STATUS, "reason": "str?", "changedBy": "str?", "at*": "ts"}),
        "OrderCancelled": (["Order"], 1, "SagaMessages.orderCancelled", {**ORDER_BASE,
            "reason*": "str", "refundRequired*": "bool", "rfqAwardId": "uuid?"}),
        "OrderDisputed": (["Order"], 1, "SagaMessages.orderDisputed", {**ORDER_BASE,
            "disputeId*": "uuid", "disputeNumber*": "str", "reason*": "str", "openedBy*": "enum:BUYER|SYSTEM",
            "claimedAmount": "money?"}),
        "OrderDisputeResolved": (["Order"], 1, "SagaMessages.disputeResolved", {**ORDER_BASE,
            "disputeId*": "uuid", "decision*": "str", "amountGross": "money?"}),
        "OrderCompleted": (["Order"], 1, "SagaMessages.orderCompleted", {**ORDER_BASE,
            "completedAt*": "ts", "onTime*": "bool", "inFull*": "bool", "leadTimeHours*": "num",
            "goodsNet*": "money", "commissionNet*": "money"}),
        "OrderRiskReviewRequested": (["Order"], 1, "SagaMessages.riskReviewRequested", {**ORDER_BASE,
            "reviewId*": "uuid", "tier": "str?", "rules*": ["str"], "reasons": ["str"], "amountGross*": "money"}),
        "OrderRiskReviewDecided": (["Order"], 1, "SagaMessages.riskReviewDecided (decision from RiskReviewService)", {**ORDER_BASE,
            "reviewId*": "uuid", "decision*": "enum:APPROVE|REJECT", "decidedBy": "str?"}),
    }),
    "inventory-commands": ("orders", "inventory-commands.md", {
        "ReserveStock": (["Order"], 1, "SagaMessages.reserveStock", {"orderId*": "uuid", "orderNumber*": "str",
            "sellerCompanyId*": "uuid", "buyerCompanyId*": "uuid",
            "lines*": [{"offerId*": "id", "productId": "id?", "sku": "str?", "qty*": "int"}],
            "dropOff": ({"lat*": "num", "lon*": "num"}, None), "expiresAt*": "ts?",
            "preferredAllocation*": [{"warehouseId*": "id", "offerId*": "id", "qty*": "int"}]}),
        "ConfirmReservation": (["Order"], 1, "SagaMessages.confirmReservation", {"orderId*": "uuid", "reservationId*": "uuid?"}),
        "ConsumeStock": (["Order"], 1, "SagaMessages.consumeStock", {"orderId*": "uuid", "reservationId*": "uuid?",
            "shipmentId*": "uuid", "warehouseId": "id?", "buyerCompanyId*": "uuid",
            "pickedQty": [{"offerId": "id", "qty": "num"}]}),
        "ReleaseReservation": (["Order"], 1, "SagaMessages.releaseReservation", {"orderId*": "uuid",
            "reservationId": "uuid?", "reason*": "str"}),
    }),
    "billing-commands": ("orders", "billing-commands.md", {
        "IssueInvoices": (["Order"], 1, "SagaMessages.issueInvoices", {"orderId*": "uuid", "orderNumber*": "str",
            "seller*": {"companyId*": "uuid"}, "buyer*": {"companyId*": "uuid"},
            "lines*": [{**ORDER_LINE, "lineVat*": "money"}], "delivery*": {"priceNet*": "money", "vatRate*": "num"},
            "goodsNet*": "money", "vat*": "money", "totalGross*": "money",
            "commission": {"ratePct*": "num", "net*": "money"}, "saleDate*": "date", "paymentDueAt*": "ts?",
            "expectedInvoiceKinds*": ["enum:GOODS|TRANSPORT"]}),
        "CancelInvoices": (["Order"], 1, "SagaMessages.cancelInvoices", {"orderId*": "uuid", "reason*": "str"}),
        "IssueCreditNote": (["Order"], 1, "SagaMessages.issueCreditNote", {"orderId*": "uuid",
            "invoiceKind*": "enum:GOODS", "amountGross*": "money",
            "reason*": "enum:DISPUTE_CREDIT|DISPUTE_REFUND|ORDER_CANCELLED", "disputeId": "uuid?", "disputeNumber": "str?"}),
        "RefundPayment": (["Order"], 1, "SagaMessages.refundPayment", {"orderId*": "uuid", "amount*": "money", "reason*": "str"}),
    }),
    "logistics-commands": ("orders", "logistics-commands.md", {
        "CreateShipments": (["Order"], 1, "SagaMessages.createShipments", {"orderId*": "uuid", "orderNumber*": "str",
            "sellerCompanyId*": "uuid", "buyerCompanyId*": "uuid", "buyerName": "str?", "sellerName": "str?",
            "pickups*": [{"warehouseId*": "id", "lines*": [{"offerId*": "id", "productId": "id?", "sku": "str?",
                                                           "name": "str?", "qty*": "dec"}]}],
            "dropOff*": {"locationId*": "id?", "lat": "num?", "lon": "num?", "address": "str"},
            "window*": WINDOW, "quoteId": "str?", "deliveryMode": "enum:PLATFORM|SELLER?",
            "deliveryPriceNet*": "money"}),
        "CancelShipments": (["Order"], 1, "SagaMessages.cancelShipments", {"orderId*": "uuid", "reason*": "str"}),
    }),
    "inventory-events": ("inventory-service", "inventory-events.md", {
        "StockReserved": (["Order"], 1, "ReservationService.publishReserved", {"orderId*": "uuid", "reservationId*": "uuid",
            "sellerCompanyId*": "uuid", "expiresAt*": "ts?",
            "allocations*": [{"warehouseId*": "uuid", "offerId*": "uuid", "productId": "uuid?", "batchNumber": "str?",
                              "qty*": "int", "expiryDate": "date?"}]}),
        "StockReservationFailed": (["Order"], 1, "ReservationService.fail", {"orderId*": "uuid", "sellerCompanyId*": "uuid",
            "missing*": [{"offerId": "uuid?", "productId": "uuid?", "sku": "str?", "requested": "int", "available": "int"}],
            "reason*": "enum:INSUFFICIENT_STOCK|OFFER_UNAVAILABLE|NO_LINES"}),
        "StockReservationReleased": (["Order"], 1, "ReservationService.release / reserve (resend)", {"orderId*": "uuid",
            "reservationId*": "uuid", "reason": "str?"}),
        "StockReservationExpired": (["Order"], 1, "ReservationService.expireDue", {"orderId*": "uuid", "reservationId*": "uuid"}),
        "StockConsumed": (["Order"], 1, "ReservationService.consume", {"orderId*": "uuid", "shipmentId*": "uuid",
            "reservationId*": "uuid", "wzNumber*": "str", "consumedAfterRelease*": "bool",
            "movements*": [{"batchNumber": "str?", "qty": "int", "warehouseId": "uuid", "offerId": "uuid", "unitCostNet": "dec"}],
            "cogsNet*": "money"}),
        "StockLevelLow": (["Offer"], 1, "LowStockMonitor.check (aggregateType Offer, aggregateId = offerId)", {
            "productId*": "uuid", "offerId*": "uuid", "sku*": "str?", "warehouseId*": "uuid", "available*": "int",
            "reorderPoint*": "int", "maxLevel": "int", "reorderQty": "int", "sellerCompanyId*": "uuid",
            "notify": ["str"]}),
        "StockReceived": (["Offer"], 1, "StockDocumentService (PZ line)", {"warehouseId*": "uuid", "productId*": "uuid",
            "offerId*": "uuid",
            "batchNumber*": "str?", "qty*": "int", "expiryDate": "date?", "documentId*": "uuid", "unitCostNet*": "dec"}),
        "GoodsReceiptPosted": (["StockDocument"], 1, "StockDocumentService (PZ)", {"documentId*": "uuid", "number*": "str",
            "warehouseId*": "uuid", "ownerCompanyId*": "uuid", "postedAt*": "ts", "lines*": [STOCK_LINE],
            "totalValueNet*": "dec"}),
        "StockAdjusted": (["StockDocument"], 1, "StockDocumentService (PW/RW/WZ/MM, storno) / StocktakeService (INW)", {
            "documentId*": "uuid", "number*": "str", "type*": "str", "warehouseId*": "uuid", "ownerCompanyId": "uuid",
            "postedAt": "ts", "targetWarehouseId": "uuid", "stocktakeId": "uuid", "reason": "str?", "reversal": "bool",
            "lines*": [STOCK_LINE], "valueNet": "dec?"}),
        "DirectSaleIssued": (["StockDocument"], 1, "TradeEvents.directSaleIssued (SalesDocumentListener: WZ posted / cancelled)", {
            "salesOrderId*": "uuid", "salesOrderNumber*": "str", "counterpartyId*": "uuid", "companyId*": "uuid",
            "counterpartyName": D("str", example=PARTNER), "warehouseId*": "uuid", "documentId*": "uuid", "documentNumber*": "str", "reversal*": "bool", "postedAt*": "ts",
            "lines*": [{"productId*": "uuid", "quantity*": "int", "revenueNet*": "dec", "costNet*": "dec?"}]}),
        "DirectPurchaseReceived": (["StockDocument"], 1, "TradeEvents.directPurchaseReceived (PurchaseDocumentListener: PZ posted / cancelled)", {
            "purchaseOrderId*": "uuid", "purchaseOrderNumber*": "str", "counterpartyId*": "uuid", "companyId*": "uuid",
            "counterpartyName": D("str", example=PARTNER), "purchaseOrderDate": D("date", example="2026-11-12"),
            "purchaseOrderSentAt": D("ts?", example="2026-11-13T09:00:00Z"),
            "expectedDate": D("date?", example="2026-11-20"), "warehouseId*": "uuid", "documentId*": "uuid", "documentNumber*": "str", "reversal*": "bool", "postedAt*": "ts",
            "lines*": [{"productId*": "uuid", "quantity*": "int", "amountNet*": "dec"}]}),
        "CostAdjusted": (["StockDocument"], 1, "StockDocumentService.emitCostAdjusted (PZK)", {"documentId*": "uuid",
            "number*": "str", "refDocNo*": "str", "offerId*": "uuid", "batchNumber*": "str?", "deltaUnitCostNet*": "dec",
            "consumedQty*": "int", "cogsAdjustmentNet*": "dec",
            "orderShares*": [{"orderId": "uuid?", "orderNo": "str?", "qty": "int"}]}),
        "BatchRecalled": (["Offer"], 1, "BatchRecallService.recall (BL-50, vault 34 §8/§10; no costs)", {
            "stockItemId*": "uuid", "batchId*": "uuid", "batchNumber*": "str", "offerId*": "uuid",
            "sellerCompanyId*": "uuid", "warehouseId*": "uuid", "reason*": "str", "recalledAt*": "ts",
            "recalledBatchIds*": ["uuid"], "affectedOrders*": ["uuid"], "affectedOrderNumbers*": ["str"],
            "affectedBuyerCompanyIds*": ["uuid"]}),
        "WarehouseUpserted": (["Warehouse"], 1, "WarehouseService", {"warehouseId*": "uuid", "ownerCompanyId*": "uuid",
            "code*": "str", "lat": "num?", "lon": "num?", "address*": "str?",
            "pickupWindows*": [{"from": "str", "to": "str", "label": "str?"}], "serviceTimeMin*": "int",
            "dockCount*": "int", "active*": "bool"}),
        "StockTransferDispatched": (["StockTransfer"], 1, "TransferService.dispatch", {**TRANSFER_BASE,
            "batches*": [{"batchId": "uuid", "batchNumber": "str", "qty": "int", "unitCost": "dec"}], "dispatchedAt*": "ts"}),
        "StockTransferReceived": (["StockTransfer"], 1, "TransferService.receive", {**TRANSFER_BASE,
            "receivedQty*": "int", "shortage*": "int",
            "batches*": [{"batchId": "uuid", "batchNumber": "str", "qty": "int"}], "receivedAt*": "ts"}),
        "RebalanceProposed": (["RebalanceProposal"], 1, "RebalanceService", {"proposalId*": "uuid", "ownerCompanyId*": "uuid",
            "offerId*": "uuid", "fromWarehouseId*": "uuid", "toWarehouseId*": "uuid", "qty*": "int",
            "benefitNet*": "dec", "transferPriceNet*": "dec", "validUntil*": "ts"}),
        "FulfilmentStarted": (["FulfilmentOrder"], 1, "FulfilmentService.pick", {"orderId*": "uuid", "orderNumber*": "str",
            "sellerCompanyId*": "uuid", "warehouseId*": "uuid", "startedAt*": "ts"}),
        "ShipmentReady": (["FulfilmentOrder"], 1, "FulfilmentService.ready", {"orderId*": "uuid", "orderNumber*": "str",
            "sellerCompanyId*": "uuid", "buyerCompanyId": "uuid?", "warehouseId*": "uuid",
            "units*": [{"sscc": "str", "type": "str", "weightKg": "num"}], "handlingUnits*": "int", "weightKg*": "num",
            "deliveryWindow": WINDOW, "readyAt*": "ts"}),
        "MasterProductUpserted": (["MasterProduct"], 1, "ModerationEvents.masterUpserted", {"masterProductId*": "uuid",
            "gtin": "str?", "name*": "str", "categoryId*": "id?", "categoryName*": "str?", "categoryPath*": ["str"],
            "topCategoryId*": "id?", "brand": "str?",
            "status*": "enum:PROVISIONAL|ACTIVE|MERGED|REJECTED|DISCONTINUED", "attributes": "obj?", "volumeL": "dec?",
            "mergedIntoId": "uuid?"}),
        "MasterProductMerged": (["MasterProduct"], 1, "ModerationEvents.masterMerged", {"fromId*": "uuid", "toId*": "uuid",
            "offerMoves*": [{"offerId": "uuid", "sellerCompanyId*": "uuid", "fromOfferArchived": "bool",
                             "targetOfferId": "uuid?"}]}),
        "ProductProposed": (["ProductProposal"], 1, "ModerationEvents.productProposed", {"proposalId*": "uuid",
            "proposerCompanyId*": "uuid", "status*": "str", "name*": "str", "gtin*": "str?", "brand": "str?",
            "categoryId": "id?", "matchScore*": "num", "masterProductId": "uuid?", "offerId": "uuid?", "submittedAt*": "ts"}),
        "ProductProposalDecided": (["ProductProposal"], 1, "ModerationEvents.proposalDecided", {"proposalId*": "uuid",
            "proposerCompanyId*": "uuid",
            "decision*": "enum:AUTO_LINKED|PROVISIONAL_CREATED|APPROVED|LINKED|REJECTED",
            "masterProductId": "uuid?", "offerId": "uuid?", "reason": "str?", "comment": "str?"}),
        "OfferUpserted": (["Offer"], 1, "PricingSupport.publishOfferUpserted, SellerOfferService, ImportService, ModerationEvents.offerUpserted (4 shapes)", {
            "offerId*": "uuid", "masterProductId*": "uuid", "sellerCompanyId*": "uuid",
            "status*": "enum:DRAFT|ACTIVE|PAUSED|ARCHIVED", "netPrice": "dec?",
            "tiers": [{"minQty": "int", "unitPrice": "dec"}], "source": "enum:IMPORT", "actor": "str",
            "sellerSku": "str?", "listPriceNet": "dec?", "vatRate": "num", "moq": "int", "orderMultiple": "int",
            "leadTimeDays": "int?"}),
        "OfferMarginOverridden": (["Offer"], 1, "OfferPricingService.override", {"offerId*": "uuid", "sellerCompanyId*": "uuid",
            "netPrice*": "dec", "marginPct*": "num", "reason*": "str", "validUntil*": "date", "approvedBy*": "str"}),
        "ProductLogisticsProfileChanged": (["Offer"], 1, "OfferPricingService.logisticsProfile", {"productId*": "uuid",
            "offerId*": "uuid", "masterProductId*": "uuid", "sellerCompanyId*": "uuid", "moq*": "int", "multiple*": "int",
            "packaging*": [PACK_LEVEL]}),
        "ProductUpserted": (["Product"], 1, "ProductService.emit", {"productId*": "uuid", "companyId*": "uuid",
            "sku*": "str", "name*": "str", "gtin": "str?", "baseUnit*": "str", "vatRate*": "str", "groupName": "str?",
            "brand": "str?", "status*": "str", "published*": "bool"}),
        "PriceContractSaved": (["PriceContract"], 1, "ContractService.publish", PRICE_CONTRACT),
        "PriceContractEnded": (["PriceContract"], 1, "ContractService.publish", PRICE_CONTRACT),
        "DirectDeliveryRequested": (["SalesOrder"], 1, "TradeEvents.directDeliveryRequested (SalesOrderService.confirm / changeDelivery); aggregateType SalesOrder, key salesOrderId, tenantId = companyId", {
            "salesOrderId*": "uuid", "number": "str?", "companyId*": "uuid", "warehouseId*": "uuid",
            "receiverName": "str?", "street*": "str", "postalCode*": "str", "city*": "str", "lat*": "num", "lng*": "num",
            "date": "date?", "windowFrom*": "str", "windowTo*": "str", "note": "str?",
            "lines*": [{"productId*": "uuid", "quantity*": "int"}]}, {"branch_after": "DirectPurchaseReceived", "example": {
                "salesOrderId": UUID_EX, "number": "ZS/2026/12/0007", "companyId": UUID_EX, "warehouseId": UUID_EX,
                "receiverName": PARTNER, "street": "ul. Długa 5", "postalCode": "31-147", "city": "Kraków",
                "lat": 50.0647, "lng": 19.945, "date": "2026-12-15", "windowFrom": "08:00", "windowTo": "16:00",
                "note": None, "lines": [{"productId": UUID_EX, "quantity": 24}]}}),
        "DirectDeliveryReady": (["SalesOrder"], 1, "TradeEvents.directDeliveryReady (SalesDocumentListener: the order became ISSUED)", {
            "salesOrderId*": "uuid", "number": "str?", "companyId*": "uuid", "warehouseId*": "uuid"}, {"branch_after": "DirectPurchaseReceived", "example": {
                "salesOrderId": UUID_EX, "number": "ZS/2026/12/0007", "companyId": UUID_EX, "warehouseId": UUID_EX}}),
        "DirectDeliveryCancelled": (["SalesOrder"], 1, "TradeEvents.directDeliveryCancelled (SalesOrderService.cancel / changeDelivery to PICKUP)", {
            "salesOrderId*": "uuid", "number": "str?", "companyId*": "uuid",
            "reason": "enum:ORDER_CANCELLED|MODE_CHANGED?"}, {"branch_after": "DirectPurchaseReceived", "example": {
                "salesOrderId": UUID_EX, "number": "ZS/2026/12/0007", "companyId": UUID_EX, "reason": "ORDER_CANCELLED"}}),
    }),
    "billing-events": ("billing-service", "billing-commands.md", {
        "InvoiceIssued": (["Order", "Invoice"], 1, "BillingEventPublisher.invoiceIssued", {"orderId*": "uuid?",
            "orderNumber*": "str?", "invoiceId*": "uuid", "invoiceNumber*": "str",
            "kind*": "enum:GOODS|TRANSPORT|COMMISSION|CORRECTION", "issuerCompanyId*": "uuid?", "buyerCompanyId*": "uuid?",
            "gross*": "money", "dueAt*": "ts?", "period": "str", "transferId": "uuid"}),
        "PaymentReceived": (["Order"], 1, "BillingEventPublisher.paymentReceived", {"orderId*": "uuid?", "orderNumber*": "str?",
            "invoiceId*": "uuid", "invoiceNumber*": "str", "issuerCompanyId*": "uuid?", "paymentId*": "uuid",
            "method*": "enum:STRIPE|BANK_TRANSFER", "amount*": "money", "invoicePaid*": "money", "invoiceBalance*": "money"}),
        "OrderPaymentCompleted": (["Order"], 1, "BillingEventPublisher.orderPaymentCompleted", {"orderId*": "uuid",
            "orderNumber*": "str?", "sellerCompanyId*": "uuid?", "buyerCompanyId*": "uuid?", "paidTotal*": "money",
            "completedAt*": "ts"}),
        "PaymentFailed": (["Order"], 1, "BillingEventPublisher.paymentFailed", {"orderId*": "uuid", "orderNumber*": "str?",
            "invoiceId*": "uuid?", "paymentId*": "uuid?", "failureCode*": "str?", "failureMessage*": "str?"}),
        "InvoiceOverdue": (["Order"], 1, "BillingEventPublisher.invoiceOverdue", {"orderId*": "uuid?", "orderNumber*": "str?",
            "invoiceId*": "uuid", "invoiceNumber*": "str", "balance*": "money", "daysOverdue*": "int"}),
        "InvoiceCancelled": (["Order"], 1, "BillingEventPublisher.invoiceCancelled", {"orderId*": "uuid?", "invoiceId*": "uuid",
            "invoiceStatus*": "enum:ISSUED|PARTIALLY_PAID|PAID|OVERDUE|CANCELLED|CORRECTED"}),
        "CreditNoteIssued": (["Order"], 1, "BillingEventPublisher.creditNoteIssued", {"orderId*": "uuid?",
            "creditNoteId*": "uuid", "creditNoteNumber*": "str", "invoiceId*": "uuid",
            "invoiceKind*": "enum:GOODS|TRANSPORT|COMMISSION|CORRECTION",
            "invoiceStatus*": "enum:ISSUED|PARTIALLY_PAID|PAID|OVERDUE|CANCELLED|CORRECTED", "gross*": "money"}),
        "RefundCompleted": (["Order"], 1, "BillingEventPublisher.refundCompleted", {"orderId*": "uuid", "amount*": "money",
            "stripeRefundId*": "str?", "reason*": "str?"}),
        "CommissionAccrued": (["Order"], 1, "BillingEventPublisher.commissionAccrued", {"orderId*": "uuid",
            "sellerCompanyId*": "uuid", "goodsNet*": "money", "commissionNet*": "money", "period*": "str"}),
        "CommissionRateChanged": (["CommissionRate"], 1, "BillingEventPublisher.commissionRateChanged", {"categoryId*": "id",
            "fromRatePct*": "num?", "toRatePct*": "num", "validFrom*": "date"}),
        "DirectInvoiceIssued": (["SalesOrder"], 1, "DirectInvoiceEvents.issued (DirectInvoiceService.issue; WS-3)", {
            "invoiceId*": "uuid", "invoiceNumber*": "str", "kind*": "enum:PROFORMA|ADVANCE|DIRECT|DIRECT_CORRECTION",
            "faKind*": "str?", "companyId*": "uuid", "salesOrderId*": "uuid", "salesOrderNumber*": "str?",
            "counterpartyId*": "uuid?", "issuedAt*": "ts", "gross*": "money", "coveredByAdvances*": "bool",
            "lines*": [{"orderLineId*": "uuid", "baseQuantity*": "int"}]}),
        "DirectInvoiceCancelled": (["SalesOrder"], 1, "DirectInvoiceEvents.cancelled (DirectInvoiceService.cancel; WS-3)", {
            "invoiceId*": "uuid", "invoiceNumber*": "str", "kind*": "enum:PROFORMA|ADVANCE|DIRECT|DIRECT_CORRECTION",
            "faKind*": "str?", "companyId*": "uuid", "salesOrderId*": "uuid", "salesOrderNumber*": "str?",
            "counterpartyId*": "uuid?", "cancelledAt*": "ts", "gross*": "money", "coveredByAdvances*": "bool",
            "lines*": [{"orderLineId*": "uuid", "baseQuantity*": "int"}]}),
        "InvoiceKsefStatusChanged": (["SalesOrder", "Invoice"], 1, "KsefEvents.statusChanged (KsefSubmissionProcessor, KsefSubmissions.retry; WS-3 Task 12)", {
            "invoiceId*": "uuid", "invoiceNumber*": "str", "kind*": "enum:PROFORMA|ADVANCE|DIRECT|DIRECT_CORRECTION",
            "companyId*": "uuid", "salesOrderId*": "uuid?",
            "ksefStatus*": "enum:NOT_APPLICABLE|PENDING|SENT|ACCEPTED|REJECTED", "ksefNumber*": "str?",
            "errorCode*": "str?", "coveredByAdvances*": "bool?"}),
    }),
    "logistics-events": ("logistic", "logistics-commands.md", {
        "ShipmentsCreated": (["Order"], 1, "ShipmentService.publishCreated", {"orderId*": "uuid", "orderNumber*": "str?",
            "buyerCompanyId": "uuid?", "sellerCompanyId": "uuid?",
            "shipments*": [{"shipmentId*": "uuid", "shipmentNumber*": "str", "warehouseId*": "uuid?", "status*": "str",
                            "load*": {"weightKg": "num", "volumeM3": "num", "palletPlaces": "num", "ldm": "num"}}], **CARRIER}),
        "ShipmentPlanned": (["Order", "Shipment"], 1, "PlanningRunService (approve)", {**SHIP_BASE, "tripId*": "uuid",
            "tripNumber*": "str", "planningRunId*": "str", "deliveryDate*": "date", "pickupEta": "ts?",
            "deliveryEta": "ts?", "allocatedCostNet": "money?", "soloCostNet": "money?", **SHIP_TAIL}),
        "ShipmentPickedUp": (["Order", "Shipment"], 1, "DriverService.pickup", {**SHIP_BASE, "tripId*": "uuid",
            "tripNumber*": "str", "pickedUpAt*": "ts", "handlingUnits*": ["str"], "sealNumber": "str?",
            "partial*": "bool", "missingHu*": ["str"], **SHIP_TAIL}),
        "SealMismatchDetected": (["Order", "Shipment"], 1, "DriverService.sealCheck", {**SHIP_BASE, "tripId*": "uuid",
            "tripNumber*": "str", "expectedSeal": "str?", "foundSeal*": "str", "comment*": "str", "photos*": "int", **SHIP_TAIL}),
        "ShipmentDeliveryFailed": (["Order", "Shipment"], 1, "DriverService.failDelivery", {**SHIP_BASE, "tripId*": "uuid",
            "tripNumber*": "str", "stage*": "enum:PICKUP|DELIVERY", "reason*": "str", "attempt*": "int", "willRetry*": "bool", **SHIP_TAIL}),
        "ShipmentDelivered": (["Order", "Shipment"], 1, "DriverService.deliver", {**SHIP_BASE, "tripId*": "uuid",
            "tripNumber*": "str", "deliveredAt*": "ts", "podId": "any", "receivedBy": "str?", "inFull*": "bool",
            "shortages*": [{"sscc": "any", "offerId": "id?", "qty": "any", "kind": "any"}], "withinWindow*": "bool", **SHIP_TAIL}),
        "ShipmentCancelled": (["Order", "Shipment"], 1, "ShipmentService.cancelShipments", {**SHIP_BASE,
            "previousStatus*": "enum:AWAITING_READINESS|READY_FOR_PLANNING|PLANNED|PICKED_UP|DELIVERED|DELIVERY_FAILED|CANCELLED",
            "removedFromTripId": "uuid?", "reason*": "str?", **SHIP_TAIL}),
        "ShipmentUnplanned": (["Shipment"], 1, "DirectShipments.returnedToPool", {**SHIP_BASE,
            "previousStatus": "enum:PLANNED", "removedFromTripId": "uuid?", "reason": "enum:TRIP_CANCELLED",
            **SHIP_TAIL}, {
            "required": ["shipmentId", "shipmentNumber", "kind", "previousStatus", "reason", "removedFromTripId"],
            "desc": "DirectShipments.returnedToPool (PlanningRunService trip cancel; kind DIRECT only): the shipment is back in READY_FOR_PLANNING",
            "example": {"orderId": None, "orderNumber": None, "shipmentId": UUID_EX, "shipmentNumber": "shipmentNumber",
                        "kind": "DIRECT", "warehouseId": UUID_EX, "buyerCompanyId": None, "sellerCompanyId": UUID_EX,
                        "previousStatus": "PLANNED", "removedFromTripId": UUID_EX, "reason": "TRIP_CANCELLED",
                        "salesOrderId": UUID_EX}}),
        "DeliveryRiskChanged": (["Order", "Shipment"], 1, "OperationsService (risk job / at-risk action)", {**SHIP_BASE,
            "previousRisk": "enum:LOW|MEDIUM|HIGH", "risk*": "enum:LOW|MEDIUM|HIGH", "slackMin*": "num", "cause": "str?",
            "tripNumber": "str?", "deliveryEta": "ts?", "action": "str", "message": "str?", "windowFrom": "ts?",
            "windowTo": "ts?", "poolDate": "date", **SHIP_TAIL}),
        "PlanningRunCompleted": (["PlanningRun"], 1, "PlanningRunService (approve)", {"planningRunId*": "str",
            "deliveryDate*": "date", "shipments*": "int", "trips*": "int", "unassigned*": "int",
            "soloCostTotal*": "money?", "planCostTotal*": "money?", "savings*": "money?", "savingsPct*": "num?",
            "kmTotal*": "num", "kmSolo*": "num", "co2KgTotal*": "num", "co2KgSolo*": "num?", "solveMillis*": "int?",
            "matrixSource*": "enum:GRAPHHOPPER|FALLBACK",
            "tripsDetail*": [{"tripId*": "uuid", "tripNumber*": "str", "vehicleType*": "str", "depotId": "str?",
                              "shipments*": "int", "sellers*": "int", "plannedKm*": "num", "emptyKm": "num",
                              "plannedCost": "money?", "peakFill": {"weight": "num", "floor": "num", "volume": "num"},
                              "co2Kg": "num"}], **CARRIER}),
        "TripCompleted": (["Trip"], 1, "DriverService.finishTrip", {"tripId*": "uuid", "tripNumber*": "str",
            "vehicleId*": "uuid?", "plannedKm*": "num", "actualKm*": "num", "plannedCost*": "money?",
            "actualCost*": "money?", "stopsDone*": "int", "stopsFailed*": "int", **CARRIER}),
        "TransportDocumentIssued": (["Trip"], 1, "DocumentService.issue", {"documentId*": "uuid", "number*": "str",
            "kind*": "enum:CMR|LOAD_PLAN|WZ|PACKING_LIST|POD", "tripId*": "uuid", "tripNumber*": "str", "stop": "int?",
            "shipmentId": "uuid?", "shipmentNumber*": "str?", "sellerCompanyIds*": ["uuid"],
            "buyerCompanyIds*": ["uuid"], **CARRIER}),
        "DockSlotsAssigned": (["DockSlot"], 1, "DockService.publishAssigned", {"sellerCompanyId*": "uuid?",
            "warehouseId*": "uuid?", "warehouse": "str?", "date*": "date", "confirmBy*": "str", "reminder*": "bool",
            "slots*": [{"slotId*": "uuid", "dock*": "str", "start*": "str", "end*": "str", "tripNumber*": "str"}]}),
        "DockSlotChanged": (["DockSlot"], 1, "DockService (change request)", {"slotId*": "uuid", "sellerCompanyId*": "uuid?",
            "warehouseId*": "uuid?", "date*": "date", "requestedStart*": "str", "requestedEnd*": "str", "reason": "str?"}),
    }),
    "rfq-events": ("rfq-service", "rfq-events.md", {
        "RfqPublished": (["Rfq"], 1, "RfqEvents.published", {**RFQ_BASE, "title*": "str", "deadline*": "ts?",
            "visibility*": "enum:CATEGORIES|INVITED|PUBLIC", "public*": "bool", "targetPriceVisible*": "bool",
            "invitedSellerIds*": ["id"], "matchedSellerIds*": ["uuid"], "categories*": ["str"],
            "lines*": [{"lineId*": "id", "type*": "enum:CATALOG|FREE_TEXT", "masterProductId": "id?", "category": "str?",
                        "name*": "str", "qty*": "num", "uom*": "str", "requiredBy": "date?", "targetUnitPriceNet": "money?"}]}),
        "BidSubmitted": (["Rfq"], 1, "RfqEvents.bidSubmitted", {**RFQ_BASE, "bidId*": "uuid", "sellerCompanyId*": "uuid",
            "revision*": "int", "linesCovered*": "int", "goodsNet*": "money", "totalNet*": "money"}),
        "BidWithdrawn": (["Rfq"], 1, "RfqEvents.bidWithdrawn", {**RFQ_BASE, "bidId*": "uuid", "sellerCompanyId*": "uuid"}),
        "CounterOfferSent": (["Rfq"], 1, "RfqEvents.counterSent", {**RFQ_BASE, "counterId*": "uuid", "bidId*": "uuid",
            "sellerCompanyId*": "uuid", "expiresAt*": "ts?",
            "lines*": [{"rfqLineId*": "id", "requestedUnitPriceNet*": "money?"}]}),
        "CounterOfferAnswered": (["Rfq"], 1, "RfqEvents.counterAnswered", {**RFQ_BASE, "counterId*": "uuid", "bidId*": "uuid",
            "sellerCompanyId*": "uuid", "decision*": "str", "newRevision": "int?"}),
        "RfqAwarded": (["Rfq"], 2, "RfqEvents.awarded", {**RFQ_BASE, "awardId*": "uuid", "bidId*": "uuid",
            "sellerCompanyId*": "uuid", "awardedBy*": "uuid?", "awardedAt*": "ts", "mode*": "str",
            "notAwardedSellerIds*": ["uuid"], "deliveryLocationId*": "id?", "requiredBy": "date?", "deliveryWindow*": WINDOW, "deliveryQuoteId": "str?",
            "deliveryPriceNet*": "money?", "goodsNet*": "money", "totalNet*": "money",
            "lines*": [{"rfqLineId*": "id", "offerId*": "id", "masterProductId": "id?", "productId": "id?", "sku": "str?",
                        "gtin": "str?", "name*": "str?", "unit": "str?", "qty*": "num", "unitPriceNet*": "money",
                        "vatRate*": "num", "lineNet*": "money", "targetUnitPriceNet": "money?",
                        "priceSource*": "enum:RFQ"}]}),
        "RfqClosed": (["Rfq"], 1, "RfqEvents.closed", {**RFQ_BASE, "reason*": "str"}),
        "RfqCancelled": (["Rfq"], 1, "RfqEvents.cancelled", {**RFQ_BASE, "reason": "str?", "message": "str?",
            "notifiedSellerIds*": ["uuid"]}),
    }),
    "user-events": ("users", "user-events-kyb.md", {
        "CompanyRegistered": (["Company"], 1, "UserEvents.companyRegistered", COMPANY_BASE),
        "CompanyVerified": (["Company"], 1, "UserEvents.companyVerified", {**COMPANY_BASE, "kybTier*": "str?",
            "verifiedAt*": "ts", "nextReverificationAt*": "date?"}),
        "CompanyBlocked": (["Company"], 1, "UserEvents.companyBlocked", {**COMPANY_BASE, "reason*": "str"}),
        "CompanyUnblocked": (["Company"], 1, "UserEvents.companyUnblocked", COMPANY_BASE),
        "CompanyVerificationChecked": (["Company"], 1, "UserEvents.verificationChecked", {"companyId*": "uuid",
            "caseId*": "uuid", "kind*": "enum:INITIAL|REVERIFICATION", "points*": "int", "kybTier*": "str",
            "flags*": ["str"], "checksStatus*": "enum:COMPLETED|PARTIAL"}),
        "CompanyReverificationRequired": (["Company"], 1, "UserEvents.companyReverificationRequired", {"companyId*": "uuid",
            "reason*": "enum:PERIODIC|REGISTRY_CHANGE|BANK_CHANGE|MANUAL", "dueAt*": "ts", "changes*": ["str"]}),
        "CompanyEntitlementsChanged": (["Company"], 1, "UserEvents.entitlementsChanged", {"companyId*": "uuid",
            "version*": "int", "plan*": "enum:START|MAGAZYN|MAGAZYN_PRO", "modules*": ["str"], "features*": ["str"],
            "maxWarehouses": "int?", "maxUsers": "int?", "maxDocumentsPerMonth": "int?"}),
        "UserInvited": (["User"], 1, "UserEvents.userInvited", USER_BASE),
        "UserRolesChanged": (["User"], 1, "UserEvents.userRolesChanged", USER_BASE),
    }),
    "integration-events": ("integration-service", "integration-events.md", {
        "ImportJobCompleted": (["ImportJob"], 1, "IntegrationEvents.importJobCompleted", {"jobId*": "str",
            "companyId*": "uuid", "type*": "str", "rowsOk*": "int", "rowsFailed*": "int"}),
        "ImportJobFailed": (["ImportJob"], 1, "IntegrationEvents.importJobFailed", {"jobId*": "str", "companyId*": "uuid",
            "reasonCode*": "str", "details": "str?"}),
        "OutboundDeliveryFailed": (["WebhookSubscription"], 1, "IntegrationEvents.outboundDeliveryFailed", {
            "subscriptionId*": "uuid", "companyId*": "uuid", "eventId*": "uuid", "attempts*": "int", "lastStatus": "int?"}),
        "RegistryCheckCompleted": (["RegistryCheck"], 1, "IntegrationEvents.registryCheckCompleted", {"checkId*": "uuid",
            "caseId*": "uuid", "companyId*": "uuid", "purpose*": "enum:VERIFICATION|RECHECK|MONITORING|BANK_CHANGE",
            "mode*": "enum:MOCK|LIVE", "status*": "enum:COMPLETED|PARTIAL", "completedAt*": "ts",
            "results*": [{"registry*": "enum:VAT_WHITELIST|REGON|KRS|CEIDG|VIES",
                          "status*": "enum:FOUND|NOT_FOUND|UNAVAILABLE", "mode*": "enum:MOCK|LIVE", "fetchedAt*": "ts",
                          "cached*": "bool", "error": "str",
                          "record": {"found": "bool", "active": "bool", "legalName": "str", "legalForm": "str",
                                     "address": {"street": "str?", "postalCode": "str?", "city": "str?"},
                                     "regon": "str", "krs": "str", "pkd": "str", "startDate": "date", "endDate": "date",
                                     "statusVat": "str", "ibans": ["str"], "ibanAssigned": "bool",
                                     "representatives": [{"firstName": "str?", "lastName": "str?", "function": "str?"}],
                                     "flags": ["str"], "vatEuValid": "bool", "entityType": "str"}}]}),
    }),
    "analytics-events": ("analytics-service", "analytics-events.md", {
        "CompanyRiskScored": (["Company"], 1, "RiskScoreService.publishChanges", {"companyId*": "uuid", "score*": "num",
            "tier*": "enum:A|B|C|D", "previousTier": "enum:A|B|C|D?",
            "factors*": {"kyb*": "num", "age*": "num", "pay*": "num", "exposure*": "num"},
            "ageDays*": "int", "computedAt*": "ts"}),
        "SellerReliabilityScored": (["Company"], 1, "RiskScoreService.publishChanges", {"companyId*": "uuid",
            "score": "num?", "badge*": "enum:NEW|OK|LOW|EXCLUDED",
            "factors*": {"otif": "num?", "cancelRate*": "num", "disputeRate*": "num", "readyOnTime": "num?"},
            "orders90d*": "int", "computedAt*": "ts"}),
    }),
}


def common():
    return {
        "$schema": "https://json-schema.org/draft/2020-12/schema",
        "$id": BASE + "common.schema.json",
        "title": "Shared value types of Nexlify event payloads",
        "description": "Conventions of docs/contracts/events/order-events.md §0 and platform-commons "
                       "(Money record, Jackson 3 ISO-8601 instants, UUID as string).",
        "$defs": {
            "uuid": {"type": "string", "format": "uuid",
                     "pattern": "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
                     "description": "java.util.UUID serialized as string"},
            "id": {"type": "string", "minLength": 1,
                   "description": "Identifier held as java.lang.String by the producer (usually a UUID, not guaranteed)"},
            "timestamp": {"type": "string", "format": "date-time",
                          "description": "java.time.Instant, ISO-8601 UTC, e.g. 2026-05-14T09:30:00Z"},
            "date": {"type": "string", "format": "date", "pattern": "^\\d{4}-\\d{2}-\\d{2}$",
                     "description": "LocalDate YYYY-MM-DD"},
            "decimalString": {"type": "string", "pattern": "^-?\\d+(\\.\\d+)?$",
                              "description": "BigDecimal rendered with toPlainString (inventory Dec.money: 2 dp)"},
            "money": {"type": "object", "description": "platform-commons Money record: amount is a decimal string",
                      "properties": {"amount": {"type": "string", "pattern": "^-?\\d+(\\.\\d{1,4})?$"},
                                     "currency": {"type": "string", "pattern": "^[A-Z]{3}$"}},
                      "required": ["amount", "currency"]},
        },
    }


def envelope():
    return {
        "$schema": "https://json-schema.org/draft/2020-12/schema",
        "$id": BASE + "envelope.schema.json",
        "title": "EventEnvelope v1",
        "description": "platform-commons com.marianciuc.nexifly.commons.messaging.EventEnvelope, written only by "
                       "OutboxWriter.write(...) inside the business transaction. Kafka key = aggregateId; headers "
                       "carry eventType, eventId, correlationId. Consumers ignore unknown fields.",
        "type": "object",
        "properties": {
            "eventId": {"$ref": C + "uuid", "description": "= outbox row id; dedupe key of IdempotentConsumer"},
            "eventType": {"type": "string", "pattern": "^[A-Z][A-Za-z]+$"},
            "eventVersion": {"type": "integer", "minimum": 1},
            "occurredAt": {"$ref": C + "timestamp"},
            "producer": {"type": "string", "description": "spring.application.name of the producer",
                         "enum": ["users", "orders", "inventory-service", "logistic", "billing-service",
                                  "notification", "analytics-service", "rfq-service", "integration-service", "unknown"]},
            "aggregateType": {"type": "string", "minLength": 1},
            "aggregateId": {"$ref": C + "uuid"},
            "correlationId": {"$ref": C + "uuid", "description": "CorrelationId.currentOrNew()"},
            "causationId": {"anyOf": [{"$ref": C + "uuid"}, {"type": "null"}],
                            "description": "eventId of the consumed message (MessageContext), null for HTTP-initiated writes"},
            "tenantId": {"anyOf": [{"$ref": C + "uuid"}, {"type": "null"}]},
            "payload": {"type": "object"},
        },
        "required": ["eventId", "eventType", "eventVersion", "occurredAt", "producer", "aggregateType",
                     "aggregateId", "correlationId", "payload"],
    }


def topic_schema(topic, producer, doc, events):
    defs, branches, examples, moved = {}, [], [], []
    for et, (aggs, ver, where, payload, *opt) in events.items():
        opt = opt[0] if opt else {}
        ps = conv(payload)
        if "required" in opt:
            ps["required"] = opt["required"]
        ps["description"] = opt.get("desc", f"Producer: {where}")
        defs[et] = ps
        then = {"properties": {"eventVersion": {"const": ver},
                               "aggregateType": {"enum": aggs},
                               "payload": {"$ref": f"#/$defs/{et}"}}}
        branch = {"if": {"properties": {"eventType": {"const": et}}, "required": ["eventType"]}, "then": then}
        if "branch_after" in opt:  # the committed schema lists this branch earlier than the event's other sections
            at = next(i for i, b in enumerate(branches) if b["if"]["properties"]["eventType"]["const"] == opt["branch_after"])
            branches.insert(at + 1 + len(moved), branch)
            moved.append(et)
        else:
            branches.append(branch)
        examples.append({
            "eventId": "0b6a4f0e-6f2c-4d0e-9a51-3f5d1e2c7a10", "eventType": et, "eventVersion": ver,
            "occurredAt": "2026-11-26T09:30:00Z", "producer": producer, "aggregateType": aggs[0],
            "aggregateId": "3f2b8c1e-0a4d-4c6e-9b7a-1d2e3f405162",
            "correlationId": "7c1d2e3f-4a5b-4c6d-8e9f-0a1b2c3d4e5f", "causationId": None,
            "tenantId": "3f2b8c1e-0a4d-4c6e-9b7a-1d2e3f405162", "payload": opt.get("example") or example(payload)})
    desc = f"Kafka topic `{topic}`; producer `{producer}`; value = EventEnvelope JSON, key = aggregateId."
    if doc:
        desc += f" Prose contract: docs/contracts/events/{doc}."
    return {
        "$schema": "https://json-schema.org/draft/2020-12/schema",
        "$id": BASE + f"{topic}.schema.json",
        "title": f"Topic {topic}",
        "description": desc,
        "allOf": [{"$ref": "envelope.schema.json"},
                  {"properties": {"eventType": {"enum": list(events)},
                                  "producer": {"const": producer}}}] + branches,
        "$defs": defs,
        "examples": examples,
    }


# the committed inventory schema ends without a newline (hand-edited in WS-6); kept byte-identical
NO_FINAL_NEWLINE = {"inventory-events.schema.json"}


def dump(name, obj):
    with open(os.path.join(OUT, name), "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=2, ensure_ascii=False)
        if name not in NO_FINAL_NEWLINE:
            f.write("\n")


os.makedirs(OUT, exist_ok=True)
dump("common.schema.json", common())
dump("envelope.schema.json", envelope())
total = 0
for topic, (producer, doc, events) in TOPICS.items():
    dump(f"{topic}.schema.json", topic_schema(topic, producer, doc, events))
    total += len(events)
    print(f"{topic}: {len(events)}")
print("topics", len(TOPICS), "eventTypes", total)
