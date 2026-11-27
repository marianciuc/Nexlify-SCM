package com.marianciuc.nexifly.rfq.domain;

import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Seller's bid on a tender (one per seller, revisions kept, note 23 I8). Field names follow {@code SellerBid}. */
@Data
public class Bid {
    public static final String DRAFT = "DRAFT";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String SHORTLISTED = "SHORTLISTED";
    public static final String COUNTERED = "COUNTERED";
    public static final String ACCEPTED = "ACCEPTED";
    public static final String PARTIALLY_ACCEPTED = "PARTIALLY_ACCEPTED";
    public static final String REJECTED = "REJECTED";
    public static final String WITHDRAWN = "WITHDRAWN";
    public static final String EXPIRED = "EXPIRED";

    /** Statuses that can still win an award (buyer-math {@code awardable}). */
    public static final Set<String> NOT_AWARDABLE = Set.of(WITHDRAWN, REJECTED, EXPIRED, DRAFT);

    private UUID id;
    private UUID rfqId;
    private UUID sellerCompanyId;
    private UUID createdBy;
    private String status = DRAFT;
    private int revision;
    private List<Line> lines = new ArrayList<>();
    private Instant validUntil;
    private String warehouseId = "";
    private String notes = "";
    private Delivery delivery;
    private Instant submittedAt;
    private UUID counterId;
    private String orderNumber;
    private Instant createdAt;
    private Instant updatedAt;

    public Line line(String rfqLineId) {
        return lines.stream().filter(l -> l.getRfqLineId().equals(rfqLineId)).findFirst().orElse(null);
    }

    /** Lines that quote something (not skipped, quantity > 0). */
    public List<Line> offeredLines() {
        return lines.stream().filter(Line::offered).toList();
    }

    public boolean expiredAt(Instant now) {
        return EXPIRED.equals(status) || (validUntil != null && !validUntil.isAfter(now));
    }

    public int leadTimeDays() {
        return offeredLines().stream().mapToInt(Line::getLeadTimeDays).max().orElse(0);
    }

    @Data
    public static class Line {
        private String rfqLineId;
        private String name = "";
        private String offerId;
        private String unitPrice = "0.00";
        private BigDecimal quantity = BigDecimal.ZERO;
        private int leadTimeDays;
        private boolean skipped;
        private Substitute substitute;
        /** Master product of the offer (descriptive lines: mapping candidate shown to the buyer). */
        private String productId;
        private String productName;

        public boolean offered() {
            return !skipped && quantity != null && quantity.signum() > 0;
        }

        /** Effective net unit price (the substitute's price when a substitute is offered). */
        public String effectivePrice() {
            return substitute != null && substitute.unitPrice() != null ? substitute.unitPrice() : unitPrice;
        }

        public String effectiveOfferId() {
            return substitute != null && substitute.offerId() != null ? substitute.offerId() : offerId;
        }
    }

    public record Substitute(String offerId, String name, String sku, String reason, String unitPrice) {
    }

    /**
     * Platform delivery quote of the bid ({@code DeliveryQuote} for the seller, {@code BuyerBidDelivery} for the
     * buyer). {@code base} + {@code perLine} allow re-quoting a subset of the lines at the award.
     * {@code estimated} = the local {@link DeliveryEstimator} formula priced it (logistic unavailable, a draft, or a
     * bid stored before the logistic quote, whose JSON has no flag); {@code quoteId} = logistic
     * {@code delivery_quotes.id} (null for an estimate); {@code source} = logistic {@code quoteSource}
     * ({@code GRAPHHOPPER}/{@code HAVERSINE}/{@code FALLBACK}) or {@value DeliveryEstimator#SOURCE}.
     */
    public record Delivery(int pallets, int distanceKm, String transport, double fuelSurchargePct, String fuelSurcharge,
                           String window, String windowFee, String total, String base, Map<String, String> perLine,
                           Boolean estimated, String quoteId, String source) {
        public Delivery {
            estimated = estimated == null || estimated;
            source = source == null || source.isBlank() ? (estimated ? DeliveryEstimator.SOURCE : source) : source;
        }

        /** Estimator quote (no logistic reference). */
        public Delivery(int pallets, int distanceKm, String transport, double fuelSurchargePct, String fuelSurcharge,
                        String window, String windowFee, String total, String base, Map<String, String> perLine) {
            this(pallets, distanceKm, transport, fuelSurchargePct, fuelSurcharge, window, windowFee, total, base,
                    perLine, true, null, DeliveryEstimator.SOURCE);
        }
    }
}
