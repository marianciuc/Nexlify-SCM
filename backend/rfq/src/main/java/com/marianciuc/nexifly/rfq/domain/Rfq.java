package com.marianciuc.nexifly.rfq.domain;

import lombok.Data;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Tender aggregate (note 23 §2). Persisted as a JSONB document; the field names follow {@code BuyerRfq}. */
@Data
public class Rfq {
    public static final String DRAFT = "DRAFT";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String CLOSED = "CLOSED";
    public static final String NEGOTIATING = "NEGOTIATING";
    public static final String AWARDED = "AWARDED";
    public static final String CANCELLED = "CANCELLED";
    /** Award status of a tender line (note 23 §3). */
    public static final String LINE_OPEN = "OPEN";
    public static final String LINE_AWARDED = "AWARDED";
    public static final String LINE_PARTIALLY_AWARDED = "PARTIALLY_AWARDED";
    public static final String LINE_NOT_AWARDED = "NOT_AWARDED";

    private UUID id;
    private String number;
    private UUID buyerCompanyId;
    private UUID createdBy;
    private String status = DRAFT;
    private String title = "";
    private Instant deadline;
    private String currency = "PLN";
    /** CATEGORIES | INVITED | PUBLIC */
    private String scope = "CATEGORIES";
    private boolean targetPriceVisible;
    private boolean partialQuantities = true;
    private boolean substitutesAllowed = true;
    private boolean awardPerLine = true;
    private boolean earlyAward;
    private String category = "";
    private String deliveryLocationId;
    private Instant deliveryBy;
    private List<RfqLine> lines = new ArrayList<>();
    private List<String> invitedSellerIds = new ArrayList<>();
    private int reachCount;
    private List<Question> questions = new ArrayList<>();
    private Weights weights = Weights.defaults();
    private List<String> shortlist = new ArrayList<>();
    /** Total | PerItem */
    private String mode = "Total";
    private List<PlanLine> plan;
    private Requote deliveryRequote;
    private AwardResult award;
    private Cancel cancel;
    private boolean counterRoundUsed;
    private UUID counterId;
    private Instant createdAt;
    private Instant publishedAt;
    private Instant closedAt;
    private Instant updatedAt;

    public RfqLine line(String lineId) {
        return lines.stream().filter(l -> l.getId().equals(lineId)).findFirst().orElse(null);
    }

    /**
     * Recomputes {@code awardStatus} / {@code awardedQuantity} of every line from the awards of this tender: the
     * quantities of all non-failed awards add up (split award, I11); a line of a failed award is {@code OPEN} again
     * (re-award, flow 43 §5) while it keeps the quantity other awards still hold.
     */
    public void refreshLineAwards(java.util.Collection<Award> awards) {
        java.util.Set<String> failed = award == null ? java.util.Set.of() : java.util.Set.copyOf(award.getFailedLineIds());
        java.util.Map<String, java.math.BigDecimal> awarded = new java.util.HashMap<>();
        for (Award a : awards) {
            if (!Award.FAILED.equals(a.getStatus())) {
                a.getLines().forEach(l -> awarded.merge(l.rfqLineId(), l.quantity(), java.math.BigDecimal::add));
            }
        }
        for (RfqLine line : lines) {
            java.math.BigDecimal qty = awarded.getOrDefault(line.getId(), java.math.BigDecimal.ZERO);
            line.setAwardedQuantity(qty);
            line.setAwardStatus(failed.contains(line.getId()) ? LINE_OPEN
                    : qty.signum() == 0 ? LINE_NOT_AWARDED
                    : qty.compareTo(line.getQuantity()) >= 0 ? LINE_AWARDED : LINE_PARTIALLY_AWARDED);
        }
    }

    public boolean inActiveState() {
        return PUBLISHED.equals(status) || CLOSED.equals(status) || NEGOTIATING.equals(status);
    }

    @Data
    public static class RfqLine {
        private String id;
        private String name = "";
        /** CATALOG | DESCRIPTIVE */
        private String source = "CATALOG";
        private String masterProductId;
        private String gtin;
        private String specification = "";
        private String category = "";
        private String unit = "szt.";
        private java.math.BigDecimal quantity = java.math.BigDecimal.ZERO;
        private String targetPrice;
        private Market market;
        /** Server-owned, note 23 §3: {@code OPEN → AWARDED | PARTIALLY_AWARDED | NOT_AWARDED}. */
        private String awardStatus = LINE_OPEN;
        /** Σ quantity of the line over the non-failed awards (a split adds up several sellers, I11). */
        private java.math.BigDecimal awardedQuantity = java.math.BigDecimal.ZERO;

        public boolean descriptive() {
            return "DESCRIPTIVE".equals(source);
        }
    }

    public record Market(int offers, String best) {
    }

    @Data
    public static class Question {
        private String id;
        private String lineId;
        private String text;
        private String author;
        private UUID authorCompanyId;
        private Instant askedAt;
        private String answer;
        private Instant answeredAt;
    }

    public record Weights(double price, double leadTime, double completeness, double reliability) {
        public static Weights defaults() {
            return new Weights(0.6, 0.15, 0.15, 0.1);
        }

        public boolean valid() {
            double sum = Math.round((price + leadTime + completeness + reliability) * 100) / 100.0;
            return sum == 1.0 && price >= 0 && leadTime >= 0 && completeness >= 0 && reliability >= 0;
        }
    }

    public record PlanLine(String rfqLineId, String sellerId, java.math.BigDecimal quantity, String mappedProductId) {
    }

    public record Requote(Instant at, java.util.Map<String, String> prices) {
    }

    public record Cancel(String reason, String message, Instant at) {
    }

    @Data
    public static class AwardResult {
        private Instant at;
        private String mode;
        private List<String> awardIds = new ArrayList<>();
        private String totalNet = "0.00";
        private String bestWholeNet;
        private String bestWholeSeller;
        private String targetNet = "0.00";
        private List<String> failedLineIds = new ArrayList<>();
    }
}
