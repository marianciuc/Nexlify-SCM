package com.marianciuc.nexifly.rfq.web;

import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Rfq;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Wire shapes of the RFQ screens, 1:1 with {@code frontend/src/api/rfq/buyer-types.ts}, {@code seller-types.ts},
 * {@code buyer-queries.ts} (AwardRfqResult), {@code seller-queries.ts} (CounterOfferView) and
 * {@code orders/purchase-types.ts} (PurchaseOrder). Money = 2-dp decimal strings, dates = ISO strings.
 */
public final class Dto {
    private Dto() {
    }

    // ================================================================== buyer

    public record BuyerRfqParams(String title, Instant deadline, String currency, String scope,
                                 Boolean targetPriceVisible, Boolean partialQuantities, Boolean substitutesAllowed,
                                 Boolean awardPerLine, Boolean earlyAward) {
    }

    public record BuyerRfqQuestion(String id, String lineId, String text, String author, Instant askedAt,
                                   String answer, Instant answeredAt) {
    }

    public record BidSubstituteRef(String name, String reason) {
    }

    public record ProductRef(String id, String name) {
    }

    /** {@code moq}: MOQ of the bid's (effective) offer, null when unknown (I11 check at the award). */
    public record BuyerBidLine(String rfqLineId, String unitPrice, BigDecimal quantity, BidSubstituteRef substitute,
                               ProductRef proposedProduct, Integer moq) {
    }

    public record BuyerBid(String id, String rfqId, String sellerId, String sellerName, String sellerCity,
                           double reliability, double onTimePct, double claimsPct, int leadTimeDays,
                           Instant submittedAt, Instant validUntil, String status, List<BuyerBidLine> lines,
                           Bid.Delivery delivery, boolean expired, boolean blocked) {
    }

    public record BuyerCounterLine(String rfqLineId, String name, String offerPrice, String buyerPrice) {
    }

    public record BuyerCounter(String id, String sellerId, String sellerName, String status, Instant createdAt,
                               Instant dueAt, List<BuyerCounterLine> lines, String comment) {
    }

    public record BuyerAwardResult(Instant at, String mode, List<String> orderIds, String totalNet,
                                   String bestWholeNet, String bestWholeSeller, String targetNet,
                                   List<String> failedLineIds) {
    }

    public record BuyerRfq(String id, String number, String status, Instant createdAt, Instant publishedAt,
                           String title, Instant deadline, String currency, String scope, boolean targetPriceVisible,
                           boolean partialQuantities, boolean substitutesAllowed, boolean awardPerLine,
                           boolean earlyAward, String category, String deliveryLocationId, Instant deliveryBy,
                           List<Rfq.RfqLine> lines, List<String> invitedSellerIds, int reachCount,
                           List<BuyerRfqQuestion> questions, List<BuyerBid> bids, BuyerCounter counter,
                           Rfq.Weights weights, List<String> shortlist, String mode, List<Rfq.PlanLine> plan,
                           Rfq.Requote deliveryRequote, BuyerAwardResult award, Rfq.Cancel cancel) {
    }

    public record RfqSellerCandidate(String id, String name, String city, String nip, double reliability,
                                     List<String> categories, List<String> productIds, boolean quotesDescriptive) {
    }

    public record BuyerRfqSummary(int offers30d, double avgOffersPerRfq, double savingsVsTargetPct) {
    }

    public record SaveRfqDraftPayload(String id, BuyerRfqParams params, List<Rfq.RfqLine> lines,
                                      List<String> invitedSellerIds) {
    }

    public record CounterLinePrice(String rfqLineId, String price) {
    }

    public record SendCounterPayload(String rfqId, String sellerId, List<CounterLinePrice> lines, String comment,
                                     Integer hours) {
    }

    public record CancelRfqPayload(String rfqId, String reason, String message) {
    }

    public record AnswerQuestionPayload(String answer) {
    }

    public record AskQuestionPayload(String text, String lineId) {
    }

    public record DeliveryRequoteRow(String sellerId, String sellerName, int linesCount, String fromBid,
                                     String current) {
    }

    public record RequotePayload(List<Rfq.PlanLine> plan) {
    }

    public record AcceptRequotePayload(List<DeliveryRequoteRow> rows) {
    }

    public record AwardRfqPayload(String rfqId, List<Rfq.PlanLine> plan, String mode) {
    }

    public record AwardRfqResult(BuyerRfq rfq, List<PurchaseOrder> orders) {
    }

    // ================================================================== seller

    public record SellerRfqLine(String id, String name, BigDecimal quantity, String unit, Instant deliveryBy,
                                boolean descriptive, String matchedOfferId, String targetPrice) {
    }

    public record SellerRfqQuestion(String id, String lineId, String text, String author, String answer,
                                    Instant askedAt, Instant answeredAt) {
    }

    public record SellerRfq(String id, String number, String title, String buyerName, String buyerLegalName,
                            String buyerCity, String deliveryAddress, String scope, String status, String category,
                            Instant deadline, String currency, boolean partialQuantities, boolean substitutesAllowed,
                            boolean awardPerLine, int negotiationRounds, boolean targetPriceVisible,
                            List<SellerRfqLine> lines, List<SellerRfqQuestion> questions) {
    }

    public record BidLine(String rfqLineId, String name, String offerId, String unitPrice, BigDecimal quantity,
                          int leadTimeDays, boolean skipped, Bid.Substitute substitute) {
    }

    /** {@code estimated} = local formula, not a logistic quote (note 23 §4.1); {@code quoteId} = logistic quote. */
    public record DeliveryQuote(int pallets, int distanceKm, String transport, double fuelSurchargePct,
                                String fuelSurcharge, String window, String windowFee, String total,
                                boolean estimated, String quoteId, String source) {
        public static DeliveryQuote of(Bid.Delivery d) {
            return d == null ? null : new DeliveryQuote(d.pallets(), d.distanceKm(), d.transport(),
                    d.fuelSurchargePct(), d.fuelSurcharge(), d.window(), d.windowFee(), d.total(),
                    d.estimated(), d.quoteId(), d.source());
        }
    }

    public record SellerBid(String id, String rfqId, String rfqNumber, String rfqTitle, String buyerName,
                            String status, List<BidLine> lines, Instant validUntil, String warehouseId, String notes,
                            DeliveryQuote delivery, String total, Instant submittedAt, String counterId,
                            String orderNumber) {
    }

    public record CounterLine(String rfqLineId, String name, String myPrice, String buyerPrice, BigDecimal quantity,
                              String unitCost) {
    }

    public record CounterLineAnswer(String rfqLineId, String answer, String newPrice) {
    }

    public record CounterOffer(String id, String bidId, String rfqId, String rfqTitle, String buyerName,
                               String status, Instant dueAt, Instant createdAt, List<CounterLine> lines,
                               double policyMinMarginPct, List<CounterLineAnswer> answers, String comment) {
    }

    public record OtherLines(String revenue, String cost) {
    }

    public record CounterDraft(List<CounterLineAnswer> answers, String comment) {
    }

    public record CounterOfferView(String id, String bidId, String rfqId, String rfqTitle, String buyerName,
                                   String status, Instant dueAt, Instant createdAt, List<CounterLine> lines,
                                   double policyMinMarginPct, List<CounterLineAnswer> answers, String comment,
                                   OtherLines otherLines, CounterDraft draft) {
    }

    public record SellerRfqBoardSummary(int submitted30d, double winRatePct, int wonLines, String wonValue) {
    }

    public record BidLinePayload(String rfqLineId, String offerId, String unitPrice, BigDecimal quantity,
                                 Integer leadTimeDays, Boolean skipped, Bid.Substitute substitute) {
    }

    public record SaveBidPayload(String rfqId, List<BidLinePayload> lines, Instant validUntil, String warehouseId,
                                 String notes, Boolean submit) {
    }

    public record AnswerCounterPayload(String counterId, List<CounterLineAnswer> answers, String comment) {
    }

    // ================================================================== orders of an award (PurchaseOrder)

    public record SellerSummary(String id, String name, String city, String nip, double score) {
    }

    public record DeliveryLocation(String id, String name, String address, String city, boolean hasGeo) {
    }

    public record Window(Instant start, Instant end) {
    }

    public record PurchaseOrderLine(String offerId, String masterProductId, String productName, String gtin,
                                    BigDecimal quantity, String unit, String unitPrice, String priceSource,
                                    String lineNet) {
    }

    public record OrderHistoryEntry(String status, Instant at, String note) {
    }

    public record PurchaseOrder(String id, String number, String checkoutGroupId, String status, boolean riskReview,
                                SellerSummary seller, Instant placedAt, String placedBy, DeliveryLocation location,
                                Window window, List<PurchaseOrderLine> lines, String goodsNet, String deliveryNet,
                                String vat, String totalGross, String paidGross, Instant paymentDueAt,
                                List<Map<String, Object>> invoices, List<OrderHistoryEntry> history) {
    }
}
