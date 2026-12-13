package com.marianciuc.nexifly.orders.web;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Response shapes, 1:1 with the frontend TS types (money = decimal strings with 2 dp, timestamps ISO-8601).
 * Optional TS fields ({@code field?: T}) are omitted when null; {@code T | null} fields are always present.
 */
public final class Views {

    private Views() {
    }

    public static String money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    // ---------------------------------------------------------------- orders/purchase-types.ts

    /** {@code lat}/{@code lon} are internal (CreateShipments drop-off) and never serialized. */
    public record DeliveryLocation(String id, String name, String address, String city, boolean hasGeo,
                                   @com.fasterxml.jackson.annotation.JsonIgnore Double lat,
                                   @com.fasterxml.jackson.annotation.JsonIgnore Double lon) {
        public DeliveryLocation(String id, String name, String address, String city, boolean hasGeo) {
            this(id, name, address, city, hasGeo, null, null);
        }
    }

    public record Seller(String id, String name, String city, String nip, int score) {
    }

    public record Window(Instant start, Instant end) {
    }

    public record PurchaseOrderLine(String offerId, String masterProductId, String productName, String gtin,
                                    int quantity, String unit, String unitPrice, String priceSource, String lineNet) {
    }

    public record OrderInvoiceRef(String id, String number, String kind, String gross, String paid, String status) {
    }

    public record OrderHistoryEntry(String status, Instant at, String note) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Shipment(String number, String trip, String driver, Instant deliveredAt, String receivedBy) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PurchaseDispute(String number, String status, String reason, Instant openedAt, String offerId,
                                  Integer quantity, String description, String claimGross) {
    }

    public record PurchaseOrder(
            String id, String number, String checkoutGroupId, String status, boolean riskReview, Seller seller,
            Instant placedAt, String placedBy, DeliveryLocation location, Window window,
            List<PurchaseOrderLine> lines, String goodsNet, String deliveryNet, String vat, String totalGross,
            String paidGross, Instant paymentDueAt, List<OrderInvoiceRef> invoices, List<OrderHistoryEntry> history,
            @JsonInclude(JsonInclude.Include.NON_NULL) Shipment shipment,
            @JsonInclude(JsonInclude.Include.NON_NULL) PurchaseDispute dispute,
            @JsonInclude(JsonInclude.Include.NON_NULL) String cancelReason,
            @JsonInclude(JsonInclude.Include.NON_NULL) String paymentFailure,
            /** ERP-import review flags of a DRAFT ({@code PRICE_MISMATCH}, {@code REVIEW}); absent otherwise. */
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> importFlags,
            Delivery delivery) {
    }

    public record PlaceOrdersResult(String checkoutGroupId, List<PurchaseOrder> orders) {
    }

    // ---------------------------------------------------------------- checkout quote

    public record DeliveryWindow(String id, Instant start, Instant end, String risk, String surcharge,
                                 boolean available) {
    }

    public record QuoteDetails(String handlingUnits, String vehicle, String route, String distanceSource,
                               String soloCost, String soloSplit, String share, String coefficient, String savings,
                               int savingsPercent) {
    }

    public record SellerDeliveryQuote(String quoteId, String sellerId, String sellerName, String sellerCity,
                                      int linesCount, String vehicle, String earliestDate,
                                      List<DeliveryWindow> windows, String defaultWindowId, String price,
                                      boolean fallback, Instant validUntil, QuoteDetails details,
                                      List<SourcingOption> sourcingOptions, Delivery delivery) {
    }

    /**
     * Who carries the order (WS-6 §5.13, §7.3): {@code mode} {@code PLATFORM} (Transport Nexlify) or {@code SELLER}
     * ("Dostawa własna"); {@code carrierName} = the seller's name for {@code SELLER}, null for the platform fleet.
     */
    public record Delivery(String mode, String carrierName) {
        public static Delivery of(String mode, String sellerName) {
            boolean seller = "SELLER".equals(mode);
            return new Delivery(seller ? "SELLER" : "PLATFORM", seller ? sellerName : null);
        }
    }

    // BL-57 (vault 39 §2.1): API extension of SellerDeliveryQuote, not yet in orders/purchase-types.ts.

    public record SourcingWarehouse(String warehouseId, String code, String name) {
    }

    public record SourcingShipment(String warehouseId, String warehouseCode, String vehicle, String soloCost,
                                   String price, String earliestDate, boolean fallback) {
    }

    public record SourcingAllocation(String warehouseId, String offerId, int qty) {
    }

    /** Ranked sourcing option of one seller: {@code chosen} is the one priced in the quote and reserved. */
    public record SourcingOption(int rank, boolean chosen, boolean onTime, List<SourcingWarehouse> warehouses,
                                 List<SourcingShipment> shipments, List<SourcingAllocation> allocation,
                                 String soloCost, String price, String eta) {
    }

    public record CheckoutQuote(List<SellerDeliveryQuote> quotes, String goodsNet, String deliveryNet,
                                String totalNet, String vat, String totalGross) {
    }

    // ---------------------------------------------------------------- orders/sales-types.ts

    public record BatchAllocation(String batch, int quantity, String unitCost) {
    }

    public record SalesOrderLine(String offerId, String masterProductId, String productName, String gtin,
                                 int quantity, String unit, String unitPrice, String priceSource, String lineNet,
                                 List<BatchAllocation> allocations) {
    }

    public record SalesBuyer(String name, String legalName, String nip, String address) {
    }

    public record GoodsIssue(String number, String status) {
    }

    public record DisputeClaim(String lineName, int quantity, String unit, String value, String description,
                               String pod) {
    }

    public record SellerDisputeResponse(String position, String comment, List<String> attachments, Instant at) {
    }

    public record SellerCancel(String reason, String message, Instant at) {
    }

    public record SalesOrder(
            String id, String number, String checkoutGroupId, String status, boolean riskReview, Seller seller,
            Instant placedAt, String placedBy, DeliveryLocation location, Window window,
            List<SalesOrderLine> lines, String goodsNet, String deliveryNet, String vat, String totalGross,
            String paidGross, Instant paymentDueAt, List<OrderInvoiceRef> invoices, List<OrderHistoryEntry> history,
            @JsonInclude(JsonInclude.Include.NON_NULL) Shipment shipment,
            @JsonInclude(JsonInclude.Include.NON_NULL) PurchaseDispute dispute,
            @JsonInclude(JsonInclude.Include.NON_NULL) String cancelReason,
            @JsonInclude(JsonInclude.Include.NON_NULL) String paymentFailure,
            SalesBuyer buyer, String stage, Instant readyBy, String pickupTrip, GoodsIssue goodsIssue,
            double commissionPct, Object costAdjustment, DisputeClaim disputeClaim,
            SellerDisputeResponse sellerResponse, SellerCancel sellerCancel, Delivery delivery) {
    }

    // ---------------------------------------------------------------- disputes/types.ts (admin)

    public record DisputeParty(String companyId, String name) {
    }

    public record DisputeInvoiceLine(String name, int quantity, String unitPriceNet, double vatRate, String net,
                                     String vat, String gross) {
    }

    public record DisputeInvoice(String number, String totalGross, DisputeInvoiceLine line) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DisputeResolution(String decision, String amount, String justification, String creditNoteNumber,
                                    Instant resolvedAt, String resolvedBy) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Dispute(String id, String number, String orderId, String orderNumber, DisputeParty buyer,
                          DisputeParty seller, String reason, String status, String buyerStatement,
                          int claimQuantity, String claimAmount, int buyerPhotos, String sellerStatement,
                          String sellerProposal, String sellerEvidence, DisputeInvoice invoice, Object delivery,
                          Instant openedAt, Instant slaDueAt, Instant paymentWindowEndsAt, String assignee,
                          DisputeResolution resolution) {
    }

    public record DisputeStats(int open, int overdue, double avgResolutionHours, double avgResolutionDeltaHours,
                               String amountOpen, int creditsThisMonth, String creditsAmountThisMonth) {
    }

    // ---------------------------------------------------------------- orders/buyer-docs-types.ts

    public record DisputeMessage(String id, String author, String role, Instant at, String text) {
    }

    public record BuyerDispute(String id, String number, String status, String reason, String orderId,
                               String orderNumber, boolean hasOrder, String sellerName, String productName,
                               int quantity, String unit, String claimGross, String resolutionGross,
                               String correctionNumber, Instant openedAt, Instant updatedAt, int buyerPhotos,
                               String description, Instant resolvedAt, String moderator, String sellerStatement,
                               Object delivery, List<DisputeMessage> messages) {
    }

    public record BuyerDisputeDetail(BuyerDispute dispute, PurchaseOrder order) {
    }

    // ---------------------------------------------------------------- finance/types.ts (risk reviews)

    public record RiskBuyer(String companyId, String name, String nip, String tier, int score, String creditLimit,
                            String debt, String paymentMethod) {
    }

    public record RiskRuleHit(String code, String label, String detail, String severity) {
    }

    public record RiskScoreFactor(String label, int points) {
    }

    public record RiskFactorRow(String factor, String value, int impact) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RiskDecision(Instant at, String by, String condition, String reason, String comment) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RiskReview(String id, String orderId, String orderNumber, RiskBuyer buyer, String sellerName,
                             String amountGross, List<RiskRuleHit> rules, List<RiskScoreFactor> factors,
                             List<RiskFactorRow> factorRows, Instant heldAt, String status, RiskDecision decision,
                             String source) {
    }

    public record RiskQueueStats(int medianDecisionMinutes, int medianDeltaMinutes, int approved7d, int decided7d) {
    }
}
